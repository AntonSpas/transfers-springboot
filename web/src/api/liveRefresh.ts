/** Как часто перечитываем данные, которые могут измениться без участия этой вкладки. */
export const LIVE_REFRESH_MS = 15_000;

/**
 * Для счетов и списков на главной и в истории: чужой перевод или возврат виден без перезагрузки. В неактивной
 * вкладке таймер стоит (`refetchIntervalInBackground` выключен по умолчанию), при возвращении данные читаются сразу.
 */
export const liveRefresh = {
  refetchInterval: LIVE_REFRESH_MS,
  refetchOnWindowFocus: 'always',
} as const;
