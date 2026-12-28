import type { TokenStore } from '../api/tokenStore';

/**
 * `restoring`: идёт проверка cookie при старте; `authenticated`: токен в памяти; `anonymous`: нужен вход;
 * `unreachable`: проверить cookie не удалось (нет связи или сервер не работает), входить пока рано.
 */
export type SessionStatus = 'restoring' | 'authenticated' | 'anonymous' | 'unreachable';

/** Почему сессии нет: `signed-out` человек вышел сам, `expired` сервер отказал в обновлении токена. */
export type EndReason = 'signed-out' | 'expired';

/**
 * Что известно о сессии. Объект заменяется целиком при каждом изменении (так нужно `useSyncExternalStore`).
 * Почта известна только после входа или регистрации в этой вкладке и только в памяти: бэкенд её не отдаёт,
 * после перезагрузки страницы её нет (план: `GET /auth/me`, см. HANDOFF).
 */
export interface SessionSnapshot {
  status: SessionStatus;
  email: string | undefined;
  endReason: EndReason | undefined;
}

/**
 * Итог обновления токена. `rejected`: сервер сказал, что refresh-токен недействителен (401), сессия кончилась.
 * `failed`: ответ не получен или сервер ответил иначе (сеть, 5xx, 429): про сессию ничего не известно.
 */
export type RefreshResult = 'ok' | 'rejected' | 'failed';

export interface SessionService {
  getStatus: () => SessionStatus;
  getSnapshot: () => SessionSnapshot;
  subscribe: (listener: () => void) => () => void;
  /** Подписка на конец сессии (выход или отказ в обновлении): здесь чистится кэш запросов. */
  onEnded: (listener: () => void) => () => void;
  /**
   * Восстановление при старте: повторный вызов, пока идёт проверка (StrictMode), возвращает тот же результат.
   * Из `unreachable` вызов повторяет проверку.
   */
  restore: () => Promise<void>;
  /** Принять токен после входа или регистрации. */
  signIn: (accessToken: string, email?: string) => void;
  /** Выход: сервер отзывает refresh-токен, состояние очищается даже если сервер недоступен. */
  signOut: () => Promise<void>;
  /** Для `apiFetch`: ответ 401 на запрос с токеном `usedToken`. true: запрос стоит повторить. */
  handleUnauthorized: (usedToken: string | undefined) => Promise<boolean>;
}

/**
 * Выполняет обновление токена по очереди во всех вкладках. Без этого две вкладки, перезагрузившиеся разом
 * (например после обновления приложения), отправили бы один и тот же refresh-токен, и бэкенд отозвал бы
 * всю сессию как украденную. Web Locks есть только в защищённом контексте (HTTPS или localhost);
 * где их нет, запрос идёт без очереди.
 */
function withRefreshLock(task: () => Promise<RefreshResult>): Promise<RefreshResult> {
  return 'locks' in navigator ? navigator.locks.request('transfers-session-refresh', task) : task();
}

export interface SessionServiceOptions {
  tokenStore: TokenStore;
  baseUrl: string;
  /** Подмена fetch для тестов; по умолчанию глобальный fetch в момент запроса. */
  fetchImpl?: typeof fetch;
  /** Только для тестов: начальный статус вместо `restoring`. */
  initialStatus?: SessionStatus;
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

  let snapshot: SessionSnapshot = {
    status: options.initialStatus ?? 'restoring',
    email: undefined,
    endReason: undefined,
  };
  const listeners = new Set<() => void>();
  const endListeners = new Set<() => void>();

  function update(change: Partial<SessionSnapshot>) {
    const next = { ...snapshot, ...change };
    if (
      next.status === snapshot.status &&
      next.email === snapshot.email &&
      next.endReason === snapshot.endReason
    ) {
      return;
    }
    snapshot = next;
    listeners.forEach((listener) => {
      listener();
    });
  }

  function endSession(reason: EndReason | undefined) {
    tokenStore.clear();
    const wasAuthenticated = snapshot.status === 'authenticated';
    update({ status: 'anonymous', email: undefined, endReason: reason });
    if (wasAuthenticated) {
      endListeners.forEach((listener) => {
        listener();
      });
    }
  }

  // Один refresh на всех: refresh-токен одноразовый, второй параллельный вызов с тем же cookie сломал бы сессию.
  // Внутри вкладки это обеспечивает `refreshing`, между вкладками замок браузера (withRefreshLock).
  let refreshing: Promise<RefreshResult> | undefined;

  function refresh(): Promise<RefreshResult> {
    refreshing ??= withRefreshLock(async (): Promise<RefreshResult> => {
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
      }
    }).finally(() => {
      refreshing = undefined;
    });
    return refreshing;
  }

  let restoring: Promise<void> | undefined;

  return {
    getStatus: () => snapshot.status,
    getSnapshot: () => snapshot,
    subscribe: (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    onEnded: (listener) => {
      endListeners.add(listener);
      return () => endListeners.delete(listener);
    },
    restore: () => {
      if (snapshot.status !== 'restoring' && snapshot.status !== 'unreachable') {
        return Promise.resolve();
      }
      // Статус остаётся `unreachable`, пока идёт повторная проверка: экран не мигает загрузкой.
      restoring ??= refresh()
        .then((result) => {
          if (result === 'ok') {
            update({ status: 'authenticated', endReason: undefined });
          } else if (result === 'rejected') {
            endSession(undefined);
          } else {
            update({ status: 'unreachable' });
          }
        })
        .finally(() => {
          restoring = undefined;
        });
      return restoring;
    },
    signIn: (accessToken, email) => {
      tokenStore.set(accessToken);
      update({ status: 'authenticated', email, endReason: undefined });
    },
    signOut: async () => {
      try {
        const response = await send('/auth/logout');
        // Тело ответа не нужно; ошибка выхода не должна держать человека в сессии.
        await response.body?.cancel();
      } catch {
        // Нет связи: локально выходим всё равно, cookie истечёт сама.
      }
      endSession('signed-out');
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
        endSession('expired');
      }
      return result === 'ok';
    },
  };
}
