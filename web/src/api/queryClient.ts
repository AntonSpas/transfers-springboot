import { QueryClient } from '@tanstack/react-query';
import { ApiError, NetworkError } from './errors';

const MAX_QUERY_RETRIES = 2;

/**
 * Повторяются только чтения и только при сбое, который может пройти сам: нет сети или 5xx.
 * Ошибки 4xx (в том числе 429) не повторяются автоматически: они не исчезнут от повтора.
 */
export function shouldRetryQuery(failureCount: number, error: unknown): boolean {
  if (failureCount >= MAX_QUERY_RETRIES) {
    return false;
  }
  if (error instanceof NetworkError) {
    return true;
  }
  return error instanceof ApiError && error.status >= 500;
}

export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: { retry: shouldRetryQuery, staleTime: 10_000 },
      // Изменения (пополнение, перевод, возврат) автоматически не повторяются никогда: повтор делает человек,
      // с тем же Idempotency-Key (задачи 2.9 и 2.12).
      mutations: { retry: false },
    },
  });
}
