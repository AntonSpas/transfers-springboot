import { NetworkError, parseApiError } from './errors';
import { quoteMoneyNumbers } from './money';
import type { TokenStore } from './tokenStore';

export interface ApiFetchOptions {
  tokenStore: TokenStore;
  /** Подмена fetch для тестов; по умолчанию берётся глобальный fetch в момент запроса. */
  fetchImpl?: typeof fetch;
  /**
   * Вызывается при ответе 401 на запрос с токеном (параметр: токен, с которым запрос ушёл).
   * Если вернула true, запрос повторяется один раз с обновлённым токеном.
   */
  onUnauthorized?: (usedToken: string | undefined) => Promise<boolean>;
}

/**
 * Запросы входа, регистрации, обновления и выхода идут по cookie и без access-токена.
 * Профиль `/auth/me` обычный защищённый запрос: лежит под тем же префиксом, но токен ему нужен.
 */
function needsToken(url: string): boolean {
  const { pathname } = new URL(url);
  return pathname === '/auth/me' || !pathname.startsWith('/auth/');
}

function isAbort(error: unknown): boolean {
  return error instanceof DOMException && error.name === 'AbortError';
}

/** Ответ с числами в денежных полях превращает в ответ со строками (см. money.ts). */
async function moneyAsStrings(response: Response): Promise<Response> {
  const contentType = response.headers.get('Content-Type') ?? '';
  if (!contentType.includes('json')) {
    return response;
  }
  const text = await response.text();
  if (text === '') {
    return response;
  }
  const headers = new Headers(response.headers);
  headers.delete('Content-Length');
  return new Response(quoteMoneyNumbers(text), {
    status: response.status,
    statusText: response.statusText,
    headers,
  });
}

/**
 * Единственная функция, через которую уходят запросы к API. Она:
 *  - добавляет `Authorization: Bearer` (кроме /auth/*, но `/auth/me` с токеном) и `Accept: application/json`
 *    (по Accept прокси Vite отличает запрос данных от перехода по адресу страницы);
 *  - превращает ответы с ошибкой в ApiError, а сетевой сбой в NetworkError (отмену запроса не трогает);
 *  - отдаёт деньги строками.
 */
export function createApiFetch(options: ApiFetchOptions): (request: Request) => Promise<Response> {
  async function send(request: Request, token: string | undefined): Promise<Response> {
    const headers = new Headers(request.headers);
    headers.set('Accept', 'application/json');
    if (token !== undefined && needsToken(request.url)) {
      headers.set('Authorization', `Bearer ${token}`);
    }
    try {
      return await (options.fetchImpl ?? globalThis.fetch)(new Request(request, { headers }));
    } catch (error) {
      if (isAbort(error)) {
        throw error;
      }
      throw new NetworkError({ cause: error });
    }
  }

  return async (request) => {
    // Тело запроса читается один раз, поэтому для возможного повтора после 401 держим копию.
    const retryCopy = options.onUnauthorized ? request.clone() : undefined;
    const token = options.tokenStore.get();
    let response = await send(request, token);

    if (
      response.status === 401 &&
      retryCopy !== undefined &&
      token !== undefined &&
      needsToken(request.url) &&
      (await options.onUnauthorized?.(token)) === true
    ) {
      await response.body?.cancel();
      response = await send(retryCopy, options.tokenStore.get());
    }

    if (!response.ok) {
      throw await parseApiError(response);
    }
    return moneyAsStrings(response);
  };
}
