import { describe, expect, it } from 'vitest';
import { describeApiError, formatWait, formatWaitWords } from './errorMessages';
import { ApiError, NetworkError } from './errors';

const err = (status: number, code: string, retryAfter?: number) =>
  new ApiError({ status, code, message: 'технический текст сервера', retryAfter });

describe('formatWait', () => {
  it.each([
    [0, '1 с'],
    [1, '1 с'],
    [45, '45 с'],
    [59.2, '60 с'],
    [60, '1 мин'],
    [61, '2 мин'],
    [600, '10 мин'],
  ])('%s -> %s', (seconds, expected) => {
    expect(formatWait(seconds)).toBe(expected);
  });
});

describe('describeApiError', () => {
  it('сеть', () => {
    expect(describeApiError(new NetworkError())).toContain('Нет связи');
  });

  it('429 с временем и без него', () => {
    expect(describeApiError(err(429, 'RATE_LIMITED', 180))).toBe(
      'Слишком много запросов. Повторите через 3 мин.',
    );
    expect(describeApiError(err(429, 'RATE_LIMITED'))).toBe(
      'Слишком много запросов. Повторите позже.',
    );
  });

  it('определяется по коду, а не по тексту сообщения', () => {
    expect(describeApiError(err(401, 'UNAUTHORIZED'))).toBe('Сессия истекла. Войдите снова.');
    expect(describeApiError(err(403, 'FORBIDDEN'))).toBe('Нет доступа к этим данным.');
    expect(describeApiError(err(503, 'RESOURCE_BUSY'))).toContain('временно недоступен');
  });

  it('сообщение сервера пользователю не показывается', () => {
    expect(describeApiError(err(400, 'SOMETHING_NEW'))).not.toContain('технический');
    expect(describeApiError(new Error('stack trace here'))).not.toContain('stack');
  });
});

describe('formatWaitWords', () => {
  it.each([
    [0, '1 секунду'],
    [1, '1 секунду'],
    [45, '45 секунд'],
    [60, '1 минуту'],
    [61, '2 минуты'],
    [840, '14 минут'],
  ])('%i с → «%s»', (seconds, expected) => {
    expect(formatWaitWords(seconds)).toBe(expected);
  });
});
