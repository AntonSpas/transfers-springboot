import { describe, expect, it } from 'vitest';
import {
  ApiError,
  NetworkError,
  parseApiError,
  parseRetryAfter,
  UNKNOWN_ERROR_CODE,
} from './errors';
import { apiErrorResponse, jsonText } from '../test/mockFetch';

const NOW = Date.parse('2026-12-22T10:00:00Z');

describe('parseApiError', () => {
  it('разбирает тело ошибки API', async () => {
    const error = await parseApiError(apiErrorResponse(409, 'EMAIL_ALREADY_REGISTERED'));
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({
      status: 409,
      code: 'EMAIL_ALREADY_REGISTERED',
      message: 'сообщение сервера для EMAIL_ALREADY_REGISTERED',
      retryAfter: undefined,
    });
    expect(error.violations).toEqual([]);
  });

  it('читает нарушения полей при VALIDATION_FAILED', async () => {
    const error = await parseApiError(
      apiErrorResponse(400, 'VALIDATION_FAILED', {
        violations: [
          { field: 'email', message: 'неверный формат' },
          { field: 'password' },
          'мусор',
        ],
      }),
    );
    expect(error.violations).toEqual([
      { field: 'email', message: 'неверный формат' },
      { field: 'password', message: undefined },
    ]);
  });

  it('429: берёт Retry-After', async () => {
    const error = await parseApiError(
      apiErrorResponse(429, 'RATE_LIMITED', { headers: { 'Retry-After': '120' } }),
    );
    expect(error.status).toBe(429);
    expect(error.code).toBe('RATE_LIMITED');
    expect(error.retryAfter).toBe(120);
  });

  it('не падает на не-JSON (страница прокси) и пустом теле', async () => {
    const html = new Response('<html>Bad gateway</html>', {
      status: 502,
      statusText: 'Bad Gateway',
    });
    expect(await parseApiError(html)).toMatchObject({
      status: 502,
      code: UNKNOWN_ERROR_CODE,
      message: 'Bad Gateway',
    });

    const empty = new Response(null, { status: 500 });
    expect(await parseApiError(empty)).toMatchObject({ status: 500, code: UNKNOWN_ERROR_CODE });
  });

  it('код берётся только из строкового непустого поля', async () => {
    expect((await parseApiError(jsonText('{"code":42}', 400))).code).toBe(UNKNOWN_ERROR_CODE);
    expect((await parseApiError(jsonText('{"code":""}', 400))).code).toBe(UNKNOWN_ERROR_CODE);
    expect((await parseApiError(jsonText('[1,2]', 400))).code).toBe(UNKNOWN_ERROR_CODE);
  });
});

describe('parseRetryAfter', () => {
  it('секунды', () => {
    expect(parseRetryAfter('0', NOW)).toBe(0);
    expect(parseRetryAfter('45', NOW)).toBe(45);
    expect(parseRetryAfter(' 30 ', NOW)).toBe(30);
  });

  it('дата HTTP: секунды до неё, вверх; прошедшая дата это 0', () => {
    expect(parseRetryAfter('Tue, 22 Dec 2026 10:01:00 GMT', NOW)).toBe(60);
    expect(parseRetryAfter('Tue, 22 Dec 2026 10:00:00 GMT', NOW + 400)).toBe(0);
    expect(parseRetryAfter('Tue, 22 Dec 2026 09:00:00 GMT', NOW)).toBe(0);
  });

  it('нет значения или оно непонятно', () => {
    expect(parseRetryAfter(null, NOW)).toBeUndefined();
    expect(parseRetryAfter('скоро', NOW)).toBeUndefined();
    expect(parseRetryAfter('-5', NOW)).toBeUndefined();
  });
});

describe('NetworkError', () => {
  it('хранит причину и отличается от ApiError', () => {
    const cause = new TypeError('Failed to fetch');
    const error = new NetworkError({ cause });
    expect(error.cause).toBe(cause);
    expect(error).not.toBeInstanceOf(ApiError);
    expect(error.name).toBe('NetworkError');
  });
});
