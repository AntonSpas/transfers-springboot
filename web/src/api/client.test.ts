import { describe, expect, it } from 'vitest';
import { apiErrorResponse, createMockFetch, jsonText } from '../test/mockFetch';
import { createApiClients, unwrap } from './client';
import { ApiError } from './errors';
import { createApiFetch } from './http';
import { createTokenStore } from './tokenStore';

const ACCOUNT_ID = '3f2b1c7e-8a4d-4b6e-9c1f-2d5e7a9b0c11';

function setup(respond: Parameters<typeof createMockFetch>[0]) {
  const tokenStore = createTokenStore();
  tokenStore.set('test-token');
  const mock = createMockFetch(respond);
  const api = createApiClients({
    baseUrl: 'http://localhost',
    fetch: createApiFetch({ tokenStore, fetchImpl: mock.fetchImpl }),
  });
  return { api, requests: mock.requests };
}

describe('клиент account-service', () => {
  it('список счетов: баланс приходит строкой', async () => {
    const { api, requests } = setup(() =>
      jsonText(
        `[{"id":"${ACCOUNT_ID}","ownerId":"u1","currency":"RUB","balance":1000.50,"createdAt":"2026-12-22T10:00:00Z"}]`,
      ),
    );
    const accounts = unwrap(await api.account.GET('/accounts'));
    expect(accounts).toHaveLength(1);
    expect(accounts[0]?.balance).toBe('1000.50');
    expect(requests[0]?.url).toBe('http://localhost/accounts');
    expect(requests[0]?.headers.get('Authorization')).toBe('Bearer test-token');
  });

  it('пополнение: Idempotency-Key в заголовке, сумма в теле числом, путь с id', async () => {
    const { api, requests } = setup(() =>
      jsonText(
        `{"id":"t1","accountId":"${ACCOUNT_ID}","type":"DEPOSIT","amount":100.50,"balanceAfter":1100.50,"createdAt":"2026-12-22T10:00:00Z"}`,
        201,
      ),
    );
    const result = await api.account.POST('/accounts/{id}/deposits', {
      params: { path: { id: ACCOUNT_ID }, header: { 'Idempotency-Key': 'attempt-1' } },
      body: { amount: '100.50' },
    });
    expect(result.response.status).toBe(201);
    expect(unwrap(result)).toMatchObject({ amount: '100.50', balanceAfter: '1100.50' });
    expect(requests[0]).toMatchObject({
      url: `http://localhost/accounts/${ACCOUNT_ID}/deposits`,
      method: 'POST',
      body: '{"amount":100.50}',
    });
    expect(requests[0]?.headers.get('Idempotency-Key')).toBe('attempt-1');
    expect(requests[0]?.headers.get('Content-Type')).toContain('application/json');
  });

  it('история: параметры страницы идут в строку запроса', async () => {
    const { api, requests } = setup(() =>
      jsonText('{"content":[],"page":1,"size":20,"totalElements":0,"totalPages":0}'),
    );
    await api.account.GET('/accounts/{accountId}/transactions', {
      params: { path: { accountId: ACCOUNT_ID }, query: { page: 1, size: 20 } },
    });
    expect(requests[0]?.url).toBe(
      `http://localhost/accounts/${ACCOUNT_ID}/transactions?page=1&size=20`,
    );
  });

  it('вход идёт без токена и тело не содержит лишнего', async () => {
    const { api, requests } = setup(() =>
      jsonText(
        '{"userId":"u1","accessToken":"token-from-server","tokenType":"Bearer","expiresIn":900}',
      ),
    );
    const auth = unwrap(
      await api.account.POST('/auth/login', {
        body: { email: 'user@example.com', password: 'test-pass-123' },
      }),
    );
    expect(auth.accessToken).toBe('token-from-server');
    expect(requests[0]?.headers.has('Authorization')).toBe(false);
    expect(requests[0]?.body).toBe('{"email":"user@example.com","password":"test-pass-123"}');
  });

  it('429 при поиске получателя: ApiError с Retry-After', async () => {
    const { api } = setup(() =>
      apiErrorResponse(429, 'RATE_LIMITED', { headers: { 'Retry-After': '30' } }),
    );
    const error: unknown = await api.account
      .GET('/accounts/lookup', { params: { query: { email: 'a@example.com', currency: 'USD' } } })
      .catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 429, code: 'RATE_LIMITED', retryAfter: 30 });
  });
});

describe('клиент transfer-service', () => {
  const transferBody = {
    fromAccountId: ACCOUNT_ID,
    toAccountId: '9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d',
    amount: '250.00',
    currency: 'RUB',
  };

  it('создание перевода: 201 с итоговым статусом', async () => {
    const { api, requests } = setup(() =>
      jsonText(
        `{"id":"t1","fromAccountId":"a","toAccountId":"b","amount":250.00,"fee":2.50,"currency":"RUB","status":"COMPLETED","createdAt":"2026-12-22T10:00:00Z","updatedAt":"2026-12-22T10:00:00Z"}`,
        201,
      ),
    );
    const result = await api.transfer.POST('/transfers', {
      params: { header: { 'Idempotency-Key': 'attempt-7' } },
      body: transferBody,
    });
    expect(result.response.status).toBe(201);
    expect(unwrap(result)).toMatchObject({ status: 'COMPLETED', amount: '250.00', fee: '2.50' });
    expect(requests[0]?.body).toContain('"amount":250.00');
    expect(requests[0]?.body).not.toContain('"250.00"');
    expect(requests[0]?.headers.get('Idempotency-Key')).toBe('attempt-7');
  });

  it('ответ 202 это успех со статусом PENDING, а не ошибка', async () => {
    const { api } = setup(() =>
      jsonText(
        `{"id":"t2","fromAccountId":"a","toAccountId":"b","amount":250.00,"fee":2.50,"currency":"RUB","status":"PENDING","createdAt":"2026-12-22T10:00:00Z","updatedAt":"2026-12-22T10:00:00Z"}`,
        202,
      ),
    );
    const result = await api.transfer.POST('/transfers', {
      params: { header: { 'Idempotency-Key': 'attempt-8' } },
      body: transferBody,
    });
    expect(result.response.status).toBe(202);
    expect(unwrap(result).status).toBe('PENDING');
  });

  it('FAILED приходит как 201 с причиной, а не как ошибка HTTP', async () => {
    const { api } = setup(() =>
      jsonText(
        `{"id":"t3","fromAccountId":"a","toAccountId":"b","amount":250.00,"fee":null,"currency":"RUB","status":"FAILED","failureReason":"INSUFFICIENT_FUNDS","createdAt":"2026-12-22T10:00:00Z","updatedAt":"2026-12-22T10:00:00Z"}`,
        201,
      ),
    );
    const transfer = unwrap(
      await api.transfer.POST('/transfers', {
        params: { header: { 'Idempotency-Key': 'k' } },
        body: transferBody,
      }),
    );
    expect(transfer).toMatchObject({
      status: 'FAILED',
      failureReason: 'INSUFFICIENT_FUNDS',
      fee: null,
    });
  });

  it('список переводов: фильтры в строке запроса, комиссия входящего null', async () => {
    const { api, requests } = setup(() =>
      jsonText(
        '{"content":[{"id":"t1","fromAccountId":"a","toAccountId":"b","amount":10.00,"fee":null,"currency":"RUB","status":"COMPLETED","direction":"INCOMING","createdAt":"2026-12-22T10:00:00Z","updatedAt":"2026-12-22T10:00:00Z"}],"page":0,"size":20,"totalElements":1,"totalPages":1}',
      ),
    );
    const page = unwrap(
      await api.transfer.GET('/transfers', {
        params: { query: { direction: 'incoming', status: 'COMPLETED', page: 0, size: 20 } },
      }),
    );
    expect(requests[0]?.url).toBe(
      'http://localhost/transfers?direction=incoming&status=COMPLETED&page=0&size=20',
    );
    expect(page.content[0]).toMatchObject({ amount: '10.00', fee: null, direction: 'INCOMING' });
    expect(page.totalElements).toBe(1);
  });

  it('INVALID_LIST_PARAMETER приходит как ApiError с кодом', async () => {
    const { api } = setup(() => apiErrorResponse(400, 'INVALID_LIST_PARAMETER'));
    await expect(
      api.transfer.GET('/transfers', { params: { query: { direction: 'sideways' } } }),
    ).rejects.toMatchObject({ status: 400, code: 'INVALID_LIST_PARAMETER' });
  });
});

describe('unwrap', () => {
  it('пустой ответ там, где ждали данные, это ошибка', () => {
    expect(() => unwrap({})).toThrow('Пустой ответ сервера');
    expect(unwrap({ data: 0 })).toBe(0);
  });
});
