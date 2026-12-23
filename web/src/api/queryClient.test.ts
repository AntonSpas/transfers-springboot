import { describe, expect, it } from 'vitest';
import { ApiError, NetworkError } from './errors';
import { createQueryClient, shouldRetryQuery } from './queryClient';

const apiError = (status: number) => new ApiError({ status, code: 'X', message: 'x' });

describe('shouldRetryQuery', () => {
  it('повторяет сетевой сбой и 5xx, но не больше двух раз', () => {
    expect(shouldRetryQuery(0, new NetworkError())).toBe(true);
    expect(shouldRetryQuery(1, apiError(503))).toBe(true);
    expect(shouldRetryQuery(2, apiError(503))).toBe(false);
    expect(shouldRetryQuery(2, new NetworkError())).toBe(false);
  });

  it('не повторяет ошибки клиента, в том числе 401, 404 и 429', () => {
    for (const status of [400, 401, 403, 404, 409, 422, 429]) {
      expect(shouldRetryQuery(0, apiError(status))).toBe(false);
    }
  });

  it('не повторяет неизвестные ошибки', () => {
    expect(shouldRetryQuery(0, new Error('программная ошибка'))).toBe(false);
  });
});

describe('createQueryClient', () => {
  it('изменения (пополнение, перевод, возврат) автоматически не повторяются', () => {
    const options = createQueryClient().getDefaultOptions();
    expect(options.mutations?.retry).toBe(false);
    expect(options.queries?.retry).toBe(shouldRetryQuery);
  });
});
