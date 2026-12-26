import { queryOptions } from '@tanstack/react-query';
import { api } from './instance';

/** Как часто перечитываем список, пока открыта страница. */
export const NOTIFICATIONS_REFRESH_MS = 15_000;
export const NOTIFICATIONS_PAGE_SIZE = 20;

/**
 * `GET /notifications` с автообновлением. Таймер живёт вместе со страницей и стоит в неактивной вкладке
 * (`refetchIntervalInBackground` выключен по умолчанию); при возвращении список читается сразу.
 */
export function notificationsQueryOptions(page: number) {
  return queryOptions({
    queryKey: ['notifications', page] as const,
    queryFn: () => api.notifications.list({ page, size: NOTIFICATIONS_PAGE_SIZE }),
    staleTime: 0,
    refetchInterval: NOTIFICATIONS_REFRESH_MS,
    refetchOnWindowFocus: 'always',
  });
}
