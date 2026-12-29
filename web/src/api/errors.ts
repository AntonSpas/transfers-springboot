/** Ошибка из тела ответа API: `{timestamp, status, code, message, violations[]}` (AI_CONTEXT.md, «Формат ошибок»). */
export interface FieldViolation {
  field?: string | undefined;
  message?: string | undefined;
}

/** Код, когда тела с кодом нет (например, 502 от прокси с HTML-страницей). */
export const UNKNOWN_ERROR_CODE = 'UNKNOWN_ERROR';

/**
 * Ответ сервера с ошибкой. Экран показывает текст по `code`, а не по `message`: сообщение сервера
 * предназначено для разработчика и может поменяться.
 */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  /** Через сколько секунд повторить (заголовок `Retry-After`, обычно у 429 и 503). */
  readonly retryAfter: number | undefined;
  readonly violations: readonly FieldViolation[];

  constructor(init: {
    status: number;
    code: string;
    message: string;
    retryAfter?: number | undefined;
    violations?: readonly FieldViolation[] | undefined;
  }) {
    super(init.message);
    this.name = 'ApiError';
    this.status = init.status;
    this.code = init.code;
    this.retryAfter = init.retryAfter;
    this.violations = init.violations ?? [];
  }
}

/** Запрос не дошёл до сервера или ответ не получен: нет сети, сервер выключен, обрыв. */
export class NetworkError extends Error {
  constructor(options?: { cause?: unknown }) {
    super('Нет связи с сервером', options);
    this.name = 'NetworkError';
  }
}

/**
 * `Retry-After`: число секунд или дата HTTP. Возвращает секунды (округление вверх) или undefined,
 * если значения нет или оно не разбирается.
 */
export function parseRetryAfter(
  value: string | null,
  now: number = Date.now(),
): number | undefined {
  if (value === null) {
    return undefined;
  }
  const text = value.trim();
  if (/^\d+$/.test(text)) {
    return Number(text);
  }
  // Отрицательные и дробные числа это не секунды и не дата HTTP: Date.parse принял бы их за год.
  if (/^[+-]?\d+(?:\.\d+)?$/.test(text)) {
    return undefined;
  }
  const date = Date.parse(text);
  if (Number.isNaN(date)) {
    return undefined;
  }
  return Math.max(0, Math.ceil((date - now) / 1000));
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function parseViolations(value: unknown): FieldViolation[] {
  if (!Array.isArray(value)) {
    return [];
  }
  const result: FieldViolation[] = [];
  for (const item of value as unknown[]) {
    if (isRecord(item)) {
      result.push({
        field: typeof item.field === 'string' ? item.field : undefined,
        message: typeof item.message === 'string' ? item.message : undefined,
      });
    }
  }
  return result;
}

/** Разбирает ответ с ошибкой. Не падает на пустом теле и на не-JSON: тогда код `UNKNOWN_ERROR`. */
export async function parseApiError(
  response: Response,
  now: number = Date.now(),
): Promise<ApiError> {
  let body: unknown;
  try {
    body = JSON.parse(await response.text());
  } catch {
    body = undefined;
  }
  const record = isRecord(body) ? body : {};
  return new ApiError({
    status: response.status,
    code: typeof record.code === 'string' && record.code !== '' ? record.code : UNKNOWN_ERROR_CODE,
    message: typeof record.message === 'string' ? record.message : response.statusText,
    retryAfter: parseRetryAfter(response.headers.get('Retry-After'), now),
    violations: parseViolations(record.violations),
  });
}
