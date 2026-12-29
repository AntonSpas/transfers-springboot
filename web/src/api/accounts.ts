import { queryOptions } from '@tanstack/react-query';
import { unwrap } from './client';
import { api } from './instance';

/** Ключ кэша списка счетов: его используют все экраны, которым нужны счета пользователя. */
export const accountsQueryKey = ['accounts'] as const;

/** `GET /accounts`: счета текущего пользователя. */
export const accountsQueryOptions = queryOptions({
  queryKey: accountsQueryKey,
  queryFn: async () => unwrap(await api.account.GET('/accounts')),
});

/** `POST /accounts`: открыть счёт в валюте (RUB, USD, EUR). */
export async function requestCreateAccount(currency: string) {
  return unwrap(await api.account.POST('/accounts', { body: { currency } }));
}

/**
 * `POST /accounts/{id}/deposits`. Ключ идемпотентности обязателен: сервер по нему отличает повтор той же попытки
 * от нового пополнения. Ответ 201 (выполнено) и 200 (повтор) для клиента одинаковы.
 */
export async function requestDeposit(params: {
  accountId: string;
  amount: string;
  idempotencyKey: string;
}) {
  return unwrap(
    await api.account.POST('/accounts/{id}/deposits', {
      params: {
        path: { id: params.accountId },
        header: { 'Idempotency-Key': params.idempotencyKey },
      },
      body: { amount: params.amount },
    }),
  );
}
