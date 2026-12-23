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
