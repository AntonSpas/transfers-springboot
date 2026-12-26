import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { accountsQueryKey } from '../api/accounts';
import { ApiError } from '../api/errors';
import { transactionsQueryKey } from '../api/transactions';
import {
  requestTransferById,
  transferQueryKey,
  transfersQueryKey,
  type Transfer,
} from '../api/transfers';

const FIRST_DELAY_MS = 1000;
const MAX_DELAY_MS = 10_000;
/** Сколько всего спрашиваем статус: фоновая задача сервера берётся за зависший перевод примерно через 60–90 с. */
export const POLL_LIMIT_MS = 120_000;

/** Паузы между запросами: 1, 2, 4, 8, дальше по 10 секунд. */
export function pollDelay(attempt: number): number {
  return Math.min(FIRST_DELAY_MS * 2 ** attempt, MAX_DELAY_MS);
}

/** 403, 404 и другие 4xx от повтора не пройдут; 429, 5xx и обрыв сети пройти могут. */
function isHopeless(error: unknown): boolean {
  return error instanceof ApiError && error.status < 500 && error.status !== 429;
}

/**
 * Следит за переводом, который вернулся в статусе PENDING: опрашивает `GET /transfers/{id}` до финального
 * статуса, но не дольше двух минут. Уход со страницы прекращает опрос.
 */
export function useTransferStatus(initial: Transfer) {
  const queryClient = useQueryClient();
  const [expired, setExpired] = useState(false);
  const waiting = initial.status === 'PENDING';

  const query = useQuery({
    queryKey: transferQueryKey(initial.id),
    queryFn: ({ signal }) => requestTransferById(initial.id, signal),
    enabled: waiting,
    // Ответ на отправку только что получен: первый запрос статуса идёт после паузы, а не сразу.
    initialData: initial,
    staleTime: Infinity,
    retry: false,
    refetchInterval: ({ state }) => {
      if (expired || state.data?.status !== 'PENDING' || isHopeless(state.error)) {
        return false;
      }
      return pollDelay(state.dataUpdateCount + state.errorUpdateCount);
    },
    // Во вкладке на фоне опрос стоит; при возвращении проверяем сразу, даже если время опроса вышло.
    refetchOnWindowFocus: ({ state }) => (state.data?.status === 'PENDING' ? 'always' : false),
  });

  // Финальный ответ на отправку показываем как есть: в кэше под этим id может лежать прежнее состояние.
  const transfer = waiting ? query.data : initial;
  const pending = transfer.status === 'PENDING';

  useEffect(() => {
    if (!waiting || !pending) {
      return;
    }
    const timer = setTimeout(() => {
      setExpired(true);
    }, POLL_LIMIT_MS);
    return () => {
      clearTimeout(timer);
    };
  }, [waiting, pending]);

  // Итог пришёл позже отправки: балансы и история уже могли измениться.
  const settled = waiting && !pending;
  const { fromAccountId, toAccountId } = initial;
  useEffect(() => {
    if (!settled) {
      return;
    }
    void queryClient.invalidateQueries({ queryKey: accountsQueryKey });
    void queryClient.invalidateQueries({ queryKey: transfersQueryKey });
    void queryClient.invalidateQueries({ queryKey: transactionsQueryKey(fromAccountId) });
    void queryClient.invalidateQueries({ queryKey: transactionsQueryKey(toAccountId) });
  }, [settled, fromAccountId, toAccountId, queryClient]);

  return {
    transfer,
    /** Две минуты прошли (или сервер не отдаёт перевод), а он всё ещё в обработке. */
    gaveUp: pending && (expired || isHopeless(query.error)),
    /** Последняя проверка не удалась, но опрос продолжается. */
    checkFailed: pending && query.isError,
  };
}
