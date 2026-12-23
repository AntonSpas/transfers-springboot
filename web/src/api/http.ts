import { NetworkError, parseApiError } from './errors';
import { quoteMoneyNumbers } from './money';
import type { TokenStore } from './tokenStore';

export interface ApiFetchOptions {
  tokenStore: TokenStore;
  /** Подмена fetch для тестов; по умолчанию берётся глобальный fetch в момент запроса. */
  fetchImpl?: typeof fetch;
}

/** Запросы входа, регистрации, обновления и выхода идут по cookie и без access-токена. */
function needsToken(url: string): boolean {
  return !new URL(url).pathname.startsWith('/auth/');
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
 *  - добавляет `Authorization: Bearer` (кроме /auth/*) и `Accept: application/json`
 *    (по Accept прокси Vite отличает запрос данных от перехода по адресу страницы);
 *  - превращает ответы с ошибкой в ApiError, а сетевой сбой в NetworkError (отмену запроса не трогает);
 *  - отдаёт деньги строками.
 */
export function createApiFetch(options: ApiFetchOptions): (request: Request) => Promise<Response> {
  return async (request) => {
    const headers = new Headers(request.headers);
    headers.set('Accept', 'application/json');
    const token = options.tokenStore.get();
    if (token !== undefined && needsToken(request.url)) {
      headers.set('Authorization', `Bearer ${token}`);
    }

    let response: Response;
    try {
      response = await (options.fetchImpl ?? globalThis.fetch)(new Request(request, { headers }));
    } catch (error) {
      if (isAbort(error)) {
        throw error;
      }
      throw new NetworkError({ cause: error });
    }

    if (!response.ok) {
      throw await parseApiError(response);
    }
    return moneyAsStrings(response);
  };
}
