import { describe, expect, it, vi } from 'vitest';
import { createApiFetch } from '../api/http';
import { ApiError } from '../api/errors';
import { createTokenStore } from '../api/tokenStore';
import { apiErrorResponse, createMockFetch, jsonText } from '../test/mockFetch';
import { createSessionService } from './sessionService';

const BASE = 'http://localhost';
const authBody = (token: string) =>
  JSON.stringify({ userId: 'u1', accessToken: token, tokenType: 'Bearer', expiresIn: 900 });

function setup(respond: Parameters<typeof createMockFetch>[0]) {
  const tokenStore = createTokenStore();
  const mock = createMockFetch(respond);
  const session = createSessionService({ tokenStore, baseUrl: BASE, fetchImpl: mock.fetchImpl });
  const apiFetch = createApiFetch({
    tokenStore,
    fetchImpl: mock.fetchImpl,
    onUnauthorized: session.handleUnauthorized,
  });
  return { tokenStore, session, apiFetch, requests: mock.requests };
}

const paths = (requests: { url: string }[]) => requests.map((r) => new URL(r.url).pathname);

describe('восстановление при старте', () => {
  it('сначала restoring, при успешном refresh токен в памяти и статус authenticated', async () => {
    const { session, tokenStore, requests } = setup(() => jsonText(authBody('tok-1')));
    expect(session.getStatus()).toBe('restoring');
    await session.restore();
    expect(session.getStatus()).toBe('authenticated');
    expect(tokenStore.get()).toBe('tok-1');
    expect(requests).toHaveLength(1);
    expect(requests[0]).toMatchObject({ method: 'POST' });
    expect(new URL(requests[0]?.url ?? '').pathname).toBe('/auth/refresh');
    expect(requests[0]?.headers.get('Accept')).toBe('application/json');
    expect(requests[0]?.headers.has('Authorization')).toBe(false);
  });

  it('без cookie (401) статус anonymous, токена нет', async () => {
    const { session, tokenStore } = setup(() => apiErrorResponse(401, 'INVALID_REFRESH_TOKEN'));
    await session.restore();
    expect(session.getStatus()).toBe('anonymous');
    expect(tokenStore.get()).toBeUndefined();
  });

  it.each([
    ['5xx', () => apiErrorResponse(503, 'SERVICE_UNAVAILABLE')],
    ['429', () => apiErrorResponse(429, 'RATE_LIMITED', { headers: { 'Retry-After': '30' } })],
    ['ответ без токена', () => jsonText('{}')],
    ['не JSON', () => new Response('<html>', { status: 200 })],
  ])('при сбое %s старт заканчивается статусом unreachable', async (_name, respond) => {
    const { session } = setup(respond);
    await session.restore();
    expect(session.getStatus()).toBe('unreachable');
  });

  it('из unreachable повторный restore проверяет снова и входит', async () => {
    let calls = 0;
    const { session, tokenStore } = setup(() => {
      calls += 1;
      return calls === 1
        ? apiErrorResponse(503, 'SERVICE_UNAVAILABLE')
        : jsonText(authBody('tok-2'));
    });
    await session.restore();
    const retry = session.restore();
    // пока идёт повторная проверка, статус не меняется
    expect(session.getStatus()).toBe('unreachable');
    await Promise.all([retry, session.restore()]);
    expect(calls).toBe(2);
    expect(session.getStatus()).toBe('authenticated');
    expect(tokenStore.get()).toBe('tok-2');
  });

  it('обновление идёт под замком браузера: вкладки не тратят один refresh-токен разом', async () => {
    // Простейшая замена Web Locks: задания выполняются строго по очереди.
    const names: string[] = [];
    let queue: Promise<unknown> = Promise.resolve();
    const request = (name: string, task: () => Promise<unknown>) => {
      names.push(name);
      const result = queue.then(task);
      queue = result;
      return result;
    };
    vi.stubGlobal('navigator', { locks: { request } });
    let running = 0;
    let maxRunning = 0;
    const respond = async () => {
      running += 1;
      maxRunning = Math.max(maxRunning, running);
      await new Promise((resolve) => setTimeout(resolve, 5));
      running -= 1;
      return jsonText(authBody('tok'));
    };
    // две вкладки: две независимые сессии
    const first = setup(respond);
    const second = setup(respond);
    await Promise.all([first.session.restore(), second.session.restore()]);
    expect(names).toEqual(['transfers-session-refresh', 'transfers-session-refresh']);
    expect(maxRunning).toBe(1);
    expect(second.session.getStatus()).toBe('authenticated');
  });

  it('нет связи: статус unreachable', async () => {
    const tokenStore = createTokenStore();
    const session = createSessionService({
      tokenStore,
      baseUrl: BASE,
      fetchImpl: () => Promise.reject(new TypeError('Failed to fetch')),
    });
    await session.restore();
    expect(session.getStatus()).toBe('unreachable');
  });

  it('повторный restore (StrictMode) не делает второй запрос: refresh-токен одноразовый', async () => {
    const { session, requests } = setup(() => jsonText(authBody('tok-1')));
    await Promise.all([session.restore(), session.restore()]);
    await session.restore();
    expect(requests).toHaveLength(1);
  });

  it('подписчики узнают о смене статуса', async () => {
    const { session } = setup(() => jsonText(authBody('tok-1')));
    const listener = vi.fn();
    const unsubscribe = session.subscribe(listener);
    await session.restore();
    expect(listener).toHaveBeenCalledTimes(1);
    unsubscribe();
    session.signIn('tok-2');
    expect(listener).toHaveBeenCalledTimes(1);
  });
});

describe('401 в обычных запросах', () => {
  it('обновляет токен и повторяет запрос один раз с новым токеном и тем же телом', async () => {
    let accountCalls = 0;
    const { session, tokenStore, apiFetch, requests } = setup((r) => {
      if (r.url.endsWith('/auth/refresh')) {
        return jsonText(authBody('new'));
      }
      accountCalls += 1;
      return accountCalls === 1 ? apiErrorResponse(401, 'UNAUTHORIZED') : jsonText('{"ok":true}');
    });
    session.signIn('old');
    const response = await apiFetch(
      new Request(`${BASE}/accounts`, { method: 'POST', body: '{"currency":"RUB"}' }),
    );
    expect(response.status).toBe(200);
    expect(paths(requests)).toEqual(['/accounts', '/auth/refresh', '/accounts']);
    expect(requests[0]?.headers.get('Authorization')).toBe('Bearer old');
    expect(requests[2]?.headers.get('Authorization')).toBe('Bearer new');
    expect(requests[2]?.body).toBe('{"currency":"RUB"}');
    expect(tokenStore.get()).toBe('new');
    expect(session.getStatus()).toBe('authenticated');
  });

  it('параллельные 401 вызывают один refresh, все запросы повторяются', async () => {
    let refreshes = 0;
    const { session, apiFetch, requests } = setup((r) => {
      if (r.url.endsWith('/auth/refresh')) {
        refreshes += 1;
        return jsonText(authBody('new'));
      }
      return r.headers.get('Authorization') === 'Bearer new'
        ? jsonText('{"ok":true}')
        : apiErrorResponse(401, 'UNAUTHORIZED');
    });
    session.signIn('old');
    const results = await Promise.all(
      ['/accounts', '/transfers', '/notifications', '/accounts/x'].map((p) =>
        apiFetch(new Request(`${BASE}${p}`)),
      ),
    );
    expect(results.map((r) => r.status)).toEqual([200, 200, 200, 200]);
    expect(refreshes).toBe(1);
    expect(requests).toHaveLength(4 + 1 + 4);
  });

  it('запрос, получивший 401 уже после обновления токена, просто повторяется без нового refresh', async () => {
    let refreshes = 0;
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const { session, apiFetch } = setup(async (r) => {
      if (r.url.endsWith('/auth/refresh')) {
        refreshes += 1;
        return jsonText(authBody('new'));
      }
      if (r.headers.get('Authorization') === 'Bearer new') {
        return jsonText('{}');
      }
      if (r.url.endsWith('/slow')) {
        await gate;
      }
      return apiErrorResponse(401, 'UNAUTHORIZED');
    });
    session.signIn('old');
    const slow = apiFetch(new Request(`${BASE}/slow`));
    await apiFetch(new Request(`${BASE}/fast`));
    release();
    expect((await slow).status).toBe(200);
    expect(refreshes).toBe(1);
  });

  it('провал refresh (401): статус anonymous, токен очищен, исходная ошибка 401 доходит до вызывающего', async () => {
    const { session, tokenStore, apiFetch, requests } = setup((r) =>
      r.url.endsWith('/auth/refresh')
        ? apiErrorResponse(401, 'INVALID_REFRESH_TOKEN')
        : apiErrorResponse(401, 'UNAUTHORIZED'),
    );
    session.signIn('old');
    const ended = vi.fn();
    session.onEnded(ended);
    await expect(apiFetch(new Request(`${BASE}/accounts`))).rejects.toMatchObject({
      status: 401,
      code: 'UNAUTHORIZED',
    });
    expect(session.getStatus()).toBe('anonymous');
    expect(tokenStore.get()).toBeUndefined();
    expect(ended).toHaveBeenCalledTimes(1);
    expect(paths(requests)).toEqual(['/accounts', '/auth/refresh']);
  });

  it('сбой refresh не по 401 (сеть, 5xx) не выкидывает из сессии', async () => {
    const { session, tokenStore, apiFetch } = setup((r) =>
      r.url.endsWith('/auth/refresh')
        ? apiErrorResponse(503, 'SERVICE_UNAVAILABLE')
        : apiErrorResponse(401, 'UNAUTHORIZED'),
    );
    session.signIn('old');
    await expect(apiFetch(new Request(`${BASE}/accounts`))).rejects.toBeInstanceOf(ApiError);
    expect(session.getStatus()).toBe('authenticated');
    expect(tokenStore.get()).toBe('old');
  });

  it('если и после обновления 401, повторов больше нет (не более одного)', async () => {
    const { session, apiFetch, requests } = setup((r) =>
      r.url.endsWith('/auth/refresh')
        ? jsonText(authBody('new'))
        : apiErrorResponse(401, 'UNAUTHORIZED'),
    );
    session.signIn('old');
    await expect(apiFetch(new Request(`${BASE}/accounts`))).rejects.toMatchObject({ status: 401 });
    expect(paths(requests)).toEqual(['/accounts', '/auth/refresh', '/accounts']);
  });

  it('401 на запросе без токена refresh не запускает', async () => {
    const { apiFetch, requests } = setup(() => apiErrorResponse(401, 'UNAUTHORIZED'));
    await expect(apiFetch(new Request(`${BASE}/accounts`))).rejects.toMatchObject({ status: 401 });
    expect(requests).toHaveLength(1);
  });

  it('401 на /auth/login (неверный пароль) не запускает refresh и не трогает сессию', async () => {
    const { session, apiFetch, requests } = setup(() =>
      apiErrorResponse(401, 'INVALID_CREDENTIALS'),
    );
    session.signIn('old');
    await expect(
      apiFetch(new Request(`${BASE}/auth/login`, { method: 'POST', body: '{}' })),
    ).rejects.toMatchObject({ code: 'INVALID_CREDENTIALS' });
    expect(requests).toHaveLength(1);
    expect(session.getStatus()).toBe('authenticated');
  });
});

describe('вход и выход', () => {
  it('signIn кладёт токен в память и делает сессию authenticated', () => {
    const { session, tokenStore } = setup(() => jsonText('{}'));
    session.signIn('tok');
    expect(tokenStore.get()).toBe('tok');
    expect(session.getStatus()).toBe('authenticated');
  });

  it('signOut вызывает POST /auth/logout, чистит токен и сообщает о конце сессии', async () => {
    const { session, tokenStore, requests } = setup(() => new Response(null, { status: 204 }));
    session.signIn('tok');
    const ended = vi.fn();
    session.onEnded(ended);
    await session.signOut();
    expect(requests).toHaveLength(1);
    expect(requests[0]).toMatchObject({ method: 'POST' });
    expect(new URL(requests[0]?.url ?? '').pathname).toBe('/auth/logout');
    expect(requests[0]?.headers.has('Authorization')).toBe(false);
    expect(tokenStore.get()).toBeUndefined();
    expect(session.getStatus()).toBe('anonymous');
    expect(ended).toHaveBeenCalledTimes(1);
  });

  it('signOut выходит локально, даже если сервер недоступен', async () => {
    const tokenStore = createTokenStore();
    const session = createSessionService({
      tokenStore,
      baseUrl: BASE,
      fetchImpl: () => Promise.reject(new TypeError('Failed to fetch')),
    });
    session.signIn('tok');
    await session.signOut();
    expect(session.getStatus()).toBe('anonymous');
    expect(tokenStore.get()).toBeUndefined();
  });

  it('токен нигде не пишется в console', async () => {
    const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((m) =>
      vi.spyOn(console, m).mockImplementation(() => undefined),
    );
    const { session, apiFetch } = setup((r) =>
      r.url.endsWith('/auth/refresh') ? jsonText(authBody('SECRET-X')) : apiErrorResponse(401, 'U'),
    );
    session.signIn('SECRET-Y');
    await apiFetch(new Request(`${BASE}/accounts`)).catch(() => undefined);
    await session.signOut();
    for (const spy of spies) {
      expect(JSON.stringify(spy.mock.calls)).not.toMatch(/SECRET/);
      spy.mockRestore();
    }
  });
});
