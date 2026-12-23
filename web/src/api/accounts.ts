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
