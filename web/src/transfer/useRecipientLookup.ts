import { useDebouncedValue } from '@mantine/hooks';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { ApiError } from '../api/errors';
import { requestRecipient } from '../api/recipient';
import { validateEmail } from '../auth/validation';

/** Пауза после набора: поиск уходит не на каждую букву, иначе лимит в 20 запросов кончается за один адрес. */
export const LOOKUP_DEBOUNCE_MS = 600;
const DEFAULT_COOLDOWN_SECONDS = 60;

export type RecipientState =
  | { kind: 'idle' }
  | { kind: 'searching' }
  | { kind: 'found'; accountId: string; name: string | undefined }
  | { kind: 'not-found' }
  | { kind: 'rate-limited'; secondsLeft: number }
  | { kind: 'error'; error: unknown; retry: () => void };

function isRateLimit(error: unknown): error is ApiError {
  return error instanceof ApiError && error.status === 429;
}

/**
 * Поиск получателя по мере ввода. Результат для пары «почта, валюта» запоминается, поэтому исправление и возврат
 * к прежнему адресу не тратят лимит. После 429 новые запросы не уходят, пока не пройдёт `Retry-After`.
 */
export function useRecipientLookup(email: string, currency: string | undefined): RecipientState {
  const queryClient = useQueryClient();
  const normalized = email.trim().toLowerCase();
  const [debounced] = useDebouncedValue(normalized, LOOKUP_DEBOUNCE_MS);
  const [cooldown, setCooldown] = useState<{ until: number; now: number } | undefined>(undefined);

  const settled = debounced === normalized;
  const ready = settled && currency !== undefined && validateEmail(debounced) === undefined;

  const lookup = useQuery({
    queryKey: ['recipient', debounced, currency],
    queryFn: async ({ signal }) => {
      try {
        return await requestRecipient(debounced, currency ?? '', signal);
      } catch (error) {
        if (isRateLimit(error)) {
          const now = Date.now();
          setCooldown({ until: now + (error.retryAfter ?? DEFAULT_COOLDOWN_SECONDS) * 1000, now });
        }
        throw error;
      }
    },
    enabled: ready && cooldown === undefined,
    // Каждый запрос идёт в счёт лимита, поэтому ничего не перезапрашиваем само.
    staleTime: 5 * 60_000,
    retry: false,
    retryOnMount: false,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });

  useEffect(() => {
    if (cooldown === undefined) {
      return;
    }
    const timer = setInterval(() => {
      const now = Date.now();
      if (now < cooldown.until) {
        setCooldown({ until: cooldown.until, now });
        return;
      }
      setCooldown(undefined);
      // Отказы по лимиту забываются, чтобы поиск того же адреса выполнился снова.
      void queryClient.resetQueries({
        queryKey: ['recipient'],
        predicate: (query) => isRateLimit(query.state.error),
      });
    }, 500);
    return () => {
      clearInterval(timer);
    };
  }, [cooldown, queryClient]);

  if (cooldown !== undefined) {
    return {
      kind: 'rate-limited',
      secondsLeft: Math.max(1, Math.ceil((cooldown.until - cooldown.now) / 1000)),
    };
  }
  if (!ready) {
    return { kind: 'idle' };
  }
  if (lookup.data !== undefined) {
    const { accountId, recipientName } = lookup.data;
    return { kind: 'found', accountId, name: recipientName ?? undefined };
  }
  if (lookup.isFetching || lookup.isPending) {
    return { kind: 'searching' };
  }
  if (lookup.error instanceof ApiError && lookup.error.code === 'RECIPIENT_NOT_FOUND') {
    return { kind: 'not-found' };
  }
  return {
    kind: 'error',
    error: lookup.error,
    retry: () => {
      void lookup.refetch();
    },
  };
}
