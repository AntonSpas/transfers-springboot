import type { TokenStore } from '../api/tokenStore';

/** `restoring`: идёт проверка cookie при старте; `authenticated`: токен в памяти; `anonymous`: нужен вход. */
export type SessionStatus = 'restoring' | 'authenticated' | 'anonymous';

/**
 * Итог обновления токена. `rejected`: сервер сказал, что refresh-токен недействителен (401), сессия кончилась.
 * `failed`: ответ не получен или сервер ответил иначе (сеть, 5xx, 429): про сессию ничего не известно.
 */
export type RefreshResult = 'ok' | 'rejected' | 'failed';

export interface SessionService {
  getStatus: () => SessionStatus;
  subscribe: (listener: () => void) => () => void;
  /** Подписка на конец сессии (выход или отказ в обновлении): здесь чистится кэш запросов. */
  onEnded: (listener: () => void) => () => void;
  /** Восстановление при старте: один раз, повторный вызов (StrictMode) возвращает тот же результат. */
  restore: () => Promise<void>;
  /** Принять токен после входа или регистрации. */
  signIn: (accessToken: string) => void;
  /** Выход: сервер отзывает refresh-токен, состояние очищается даже если сервер недоступен. */
  signOut: () => Promise<void>;
  /** Для `apiFetch`: ответ 401 на запрос с токеном `usedToken`. true: запрос стоит повторить. */
  handleUnauthorized: (usedToken: string | undefined) => Promise<boolean>;
}

export interface SessionServiceOptions {
  tokenStore: TokenStore;
  baseUrl: string;
  /** Подмена fetch для тестов; по умолчанию глобальный fetch в момент запроса. */
  fetchImpl?: typeof fetch;
}

function isAuthResponse(value: unknown): value is { accessToken: string } {
  return (
    typeof value === 'object' &&
    value !== null &&
    'accessToken' in value &&
    typeof value.accessToken === 'string' &&
    value.accessToken !== ''
  );
}

/**
 * Состояние сессии вне React: токен в памяти, обновление по cookie, выход.
 * Обновление идёт обычным fetch, а не через `apiFetch`, чтобы 401 на самом refresh не вызвал новый refresh.
 * Токены нигде не логируются.
 */
export function createSessionService(options: SessionServiceOptions): SessionService {
  const { tokenStore, baseUrl } = options;
  const send = (path: string): Promise<Response> =>
    (options.fetchImpl ?? globalThis.fetch)(
      new Request(new URL(path, baseUrl), {
        method: 'POST',
        headers: { Accept: 'application/json' },
        credentials: 'same-origin',
      }),
    );

  let status: SessionStatus = 'restoring';
  const listeners = new Set<() => void>();
  const endListeners = new Set<() => void>();

  function setStatus(next: SessionStatus) {
    if (next === status) {
      return;
    }
    status = next;
    listeners.forEach((listener) => {
      listener();
    });
  }

  function endSession() {
    tokenStore.clear();
    const wasAuthenticated = status === 'authenticated';
    setStatus('anonymous');
    if (wasAuthenticated) {
      endListeners.forEach((listener) => {
        listener();
      });
    }
  }

  // Один refresh на всех: refresh-токен одноразовый, второй параллельный вызов с тем же cookie сломал бы сессию.
  let refreshing: Promise<RefreshResult> | undefined;

  function refresh(): Promise<RefreshResult> {
    refreshing ??= (async (): Promise<RefreshResult> => {
      try {
        const response = await send('/auth/refresh');
        if (response.status === 401) {
          return 'rejected';
        }
        if (!response.ok) {
          return 'failed';
        }
        const body: unknown = await response.json();
        if (!isAuthResponse(body)) {
          return 'failed';
        }
        tokenStore.set(body.accessToken);
        return 'ok';
      } catch {
        return 'failed';
      } finally {
        refreshing = undefined;
      }
    })();
    return refreshing;
  }

  let restoring: Promise<void> | undefined;

  return {
    getStatus: () => status,
    subscribe: (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    onEnded: (listener) => {
      endListeners.add(listener);
      return () => endListeners.delete(listener);
    },
    restore: () => {
      restoring ??= refresh().then((result) => {
        if (result === 'ok') {
          setStatus('authenticated');
        } else {
          endSession();
        }
      });
      return restoring;
    },
    signIn: (accessToken) => {
      tokenStore.set(accessToken);
      setStatus('authenticated');
    },
    signOut: async () => {
      try {
        const response = await send('/auth/logout');
        // Тело ответа не нужно; ошибка выхода не должна держать человека в сессии.
        await response.body?.cancel();
      } catch {
        // Нет связи: локально выходим всё равно, cookie истечёт сама.
      }
      endSession();
    },
    handleUnauthorized: async (usedToken) => {
      if (usedToken === undefined) {
        return false;
      }
      // Пока шёл этот запрос, токен уже обновили (другой 401 успел раньше): достаточно повторить.
      const current = tokenStore.get();
      if (current !== undefined && current !== usedToken) {
        return true;
      }
      const result = await refresh();
      if (result === 'rejected') {
        endSession();
      }
      return result === 'ok';
    },
  };
}
