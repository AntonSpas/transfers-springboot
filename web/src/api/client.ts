import createClient from 'openapi-fetch';
import type { paths as AccountPaths } from './generated/account';
import type { paths as TransferPaths } from './generated/transfer';
import { stringifyWithMoney } from './money';

export interface ApiClientOptions {
  baseUrl: string;
  fetch: (request: Request) => Promise<Response>;
}

/**
 * Типизированные клиенты сервисов. Адреса одного источника: прокси Vite раскладывает их по сервисам.
 * Ошибки HTTP приходят исключением (ApiError), поэтому в `result` остаётся только успешное `data`.
 */
export function createApiClients(options: ApiClientOptions) {
  const common = {
    baseUrl: options.baseUrl,
    fetch: options.fetch,
    bodySerializer: stringifyWithMoney,
  };
  return {
    account: createClient<AccountPaths>(common),
    transfer: createClient<TransferPaths>(common),
  };
}

export type ApiClients = ReturnType<typeof createApiClients>;

/** Достаёт тело успешного ответа; пустой ответ там, где ждали данные, это ошибка. */
export function unwrap<T>(result: { data?: T }): T {
  if (result.data === undefined) {
    throw new Error('Пустой ответ сервера');
  }
  return result.data;
}
