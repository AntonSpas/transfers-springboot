import { afterEach, beforeEach, describe, expect, it, vi, type MockInstance } from 'vitest';
import { apiErrorResponse, createMockFetch, jsonText } from '../test/mockFetch';
import { ApiError, NetworkError } from './errors';
import { createApiFetch } from './http';
import { createTokenStore } from './tokenStore';

const SECRET_TOKEN = 'test-access-token-value';

function setup(respond: Parameters<typeof createMockFetch>[0]) {
  const tokenStore = createTokenStore();
  const mock = createMockFetch(respond);
  const apiFetch = createApiFetch({ tokenStore, fetchImpl: mock.fetchImpl });
  return { tokenStore, apiFetch, requests: mock.requests };
}

const get = (path: string) => new Request(`http://localhost${path}`);

describe('заголовки', () => {
  it('добавляет Authorization и Accept, когда токен есть', async () => {
    const { tokenStore, apiFetch, requests } = setup(() => jsonText('{}'));
    tokenStore.set(SECRET_TOKEN);
    await apiFetch(get('/accounts'));
    expect(requests[0]?.headers.get('Authorization')).toBe(`Bearer ${SECRET_TOKEN}`);
    expect(requests[0]?.headers.get('Accept')).toBe('application/json');
  });

  it('без токена Authorization не добавляется, Accept остаётся', async () => {
    const { apiFetch, requests } = setup(() => jsonText('{}'));
    await apiFetch(get('/accounts'));
    expect(requests[0]?.headers.has('Authorization')).toBe(false);
    expect(requests[0]?.headers.get('Accept')).toBe('application/json');
  });

  it('на /auth/* токен не отправляется (вход, обновление и выход идут по cookie)', async () => {
    const { tokenStore, apiFetch, requests } = setup(() => jsonText('{}'));
    tokenStore.set(SECRET_TOKEN);
    for (const path of ['/auth/login', '/auth/register', '/auth/refresh', '/auth/logout']) {
      await apiFetch(new Request(`http://localhost${path}`, { method: 'POST' }));
    }
    expect(requests.map((r) => r.headers.has('Authorization'))).toEqual([
      false,
      false,
      false,
      false,
    ]);
  });

  it('/auth/me это обычный защищённый запрос: токен отправляется', async () => {
    const { tokenStore, apiFetch, requests } = setup(() => jsonText('{}'));
    tokenStore.set(SECRET_TOKEN);
    await apiFetch(get('/auth/me'));
    expect(requests[0]?.headers.get('Authorization')).toBe(`Bearer ${SECRET_TOKEN}`);
  });

  it('новый токен используется со следующего запроса, после очистки токена нет', async () => {
    const { tokenStore, apiFetch, requests } = setup(() => jsonText('{}'));
    tokenStore.set('first');
    await apiFetch(get('/accounts'));
    tokenStore.set('second');
    await apiFetch(get('/accounts'));
    tokenStore.clear();
    await apiFetch(get('/accounts'));
    expect(requests.map((r) => r.headers.get('Authorization'))).toEqual([
      'Bearer first',
      'Bearer second',
      null,
    ]);
  });

  it('сохраняет заголовки запроса, например Idempotency-Key', async () => {
    const { apiFetch, requests } = setup(() => jsonText('{}'));
    await apiFetch(
      new Request('http://localhost/transfers', {
        method: 'POST',
        headers: { 'Idempotency-Key': 'key-1', 'Content-Type': 'application/json' },
        body: '{"a":1}',
      }),
    );
    expect(requests[0]?.headers.get('Idempotency-Key')).toBe('key-1');
    expect(requests[0]?.headers.get('Content-Type')).toBe('application/json');
    expect(requests[0]?.body).toBe('{"a":1}');
  });
});

describe('ошибки', () => {
  it('ответ с ошибкой становится ApiError с кодом и статусом', async () => {
    const { apiFetch } = setup(() => apiErrorResponse(401, 'UNAUTHORIZED'));
    await expect(apiFetch(get('/accounts'))).rejects.toMatchObject({
      name: 'ApiError',
      status: 401,
      code: 'UNAUTHORIZED',
    });
  });

  it('429 несёт Retry-After', async () => {
    const { apiFetch } = setup(() =>
      apiErrorResponse(429, 'RATE_LIMITED', { headers: { 'Retry-After': '90' } }),
    );
    const error: unknown = await apiFetch(get('/accounts/lookup')).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 429, code: 'RATE_LIMITED', retryAfter: 90 });
  });

  it('коды 4xx и 5xx не считаются успехом, в том числе 503 с повтором', async () => {
    for (const [status, code] of [
      [400, 'VALIDATION_FAILED'],
      [403, 'FORBIDDEN'],
      [404, 'ACCOUNT_NOT_FOUND'],
      [409, 'IDEMPOTENCY_KEY_REUSED'],
      [422, 'INVALID_AMOUNT_PRECISION'],
      [502, 'UPSTREAM_ERROR'],
      [503, 'RESOURCE_BUSY'],
    ] as const) {
      const { apiFetch } = setup(() => apiErrorResponse(status, code));
      await expect(apiFetch(get('/x'))).rejects.toMatchObject({ status, code });
    }
  });

  it('сбой сети становится NetworkError с причиной', async () => {
    const failure = new TypeError('Failed to fetch');
    const apiFetch = createApiFetch({
      tokenStore: createTokenStore(),
      fetchImpl: () => Promise.reject(failure),
    });
    const error: unknown = await apiFetch(get('/accounts')).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(NetworkError);
    expect((error as NetworkError).cause).toBe(failure);
  });

  it('отмена запроса не превращается в NetworkError', async () => {
    const abort = new DOMException('Aborted', 'AbortError');
    const apiFetch = createApiFetch({
      tokenStore: createTokenStore(),
      fetchImpl: () => Promise.reject(abort),
    });
    await expect(apiFetch(get('/accounts'))).rejects.toBe(abort);
  });

  it('2xx (в том числе 202 и 201) отдаются как успех', async () => {
    for (const status of [200, 201, 202]) {
      const { apiFetch } = setup(() => jsonText('{"ok":true}', status));
      const response = await apiFetch(get('/x'));
      expect(response.status).toBe(status);
    }
  });
});

describe('деньги в ответе', () => {
  it('числа денежных полей приходят строками, остальные числа остаются числами', async () => {
    const { apiFetch } = setup(() => jsonText('{"accountId":"a","balance":2500.50,"page":0}'));
    const body: unknown = await (await apiFetch(get('/accounts/a/balance'))).json();
    expect(body).toEqual({ accountId: 'a', balance: '2500.50', page: 0 });
  });

  it('пустой ответ 204 и ответ не JSON проходят без изменений', async () => {
    const empty = setup(() => new Response(null, { status: 204 }));
    expect(
      (await empty.apiFetch(new Request('http://localhost/auth/logout', { method: 'POST' })))
        .status,
    ).toBe(204);

    const text = setup(
      () => new Response('ok', { status: 200, headers: { 'Content-Type': 'text/plain' } }),
    );
    expect(await (await text.apiFetch(get('/x'))).text()).toBe('ok');
  });
});

describe('секреты', () => {
  const methods = ['log', 'info', 'warn', 'error', 'debug'] as const;
  const spies: MockInstance[] = [];

  beforeEach(() => {
    for (const method of methods) {
      spies.push(vi.spyOn(console, method).mockImplementation(() => undefined));
    }
  });

  afterEach(() => {
    for (const spy of spies.splice(0)) {
      spy.mockRestore();
    }
  });

  it('токен не пишется в консоль ни при успехе, ни при ошибке', async () => {
    const ok = setup(() => jsonText('{}'));
    ok.tokenStore.set(SECRET_TOKEN);
    await ok.apiFetch(get('/accounts'));

    const failed = setup(() => apiErrorResponse(500, 'INTERNAL_ERROR'));
    failed.tokenStore.set(SECRET_TOKEN);
    await failed.apiFetch(get('/accounts')).catch(() => undefined);

    for (const spy of spies) {
      expect(JSON.stringify(spy.mock.calls)).not.toContain(SECRET_TOKEN);
    }
  });

  it('токен не попадает в localStorage и sessionStorage', async () => {
    const { tokenStore, apiFetch } = setup(() => jsonText('{}'));
    tokenStore.set(SECRET_TOKEN);
    await apiFetch(get('/accounts'));
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
    expect(document.cookie).toBe('');
  });
});
