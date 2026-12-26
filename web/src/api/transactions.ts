import { infiniteQueryOptions } from '@tanstack/react-query';
import { unwrap } from './client';
import { api } from './instance';

export const TRANSACTIONS_PAGE_SIZE = 20;

/** Ключ кэша операций одного счёта; после пополнения или перевода инвалидируется. */
export const transactionsQueryKey = (accountId: string) => ['transactions', accountId] as const;

/**
 * `GET /accounts/{accountId}/transactions`: проводки, новые сверху, постранично (page с нуля).
 * Следующая страница есть, пока номер меньше `totalPages`.
 */
export function transactionsQueryOptions(accountId: string) {
  return infiniteQueryOptions({
    queryKey: transactionsQueryKey(accountId),
    queryFn: async ({ pageParam }) =>
      unwrap(
        await api.account.GET('/accounts/{accountId}/transactions', {
          params: {
            path: { accountId },
            query: { page: pageParam, size: TRANSACTIONS_PAGE_SIZE },
          },
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: (last) => (last.page + 1 < last.totalPages ? last.page + 1 : undefined),
  });
}
