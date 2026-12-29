import { unwrap } from './client';
import { api } from './instance';

/** `GET /accounts/lookup`: счёт получателя по почте и валюте. Лимит сервера: 20 запросов за 10 минут. */
export async function requestRecipient(email: string, currency: string, signal?: AbortSignal) {
  return unwrap(
    await api.account.GET('/accounts/lookup', {
      params: { query: { email, currency } },
      ...(signal ? { signal } : {}),
    }),
  );
}
