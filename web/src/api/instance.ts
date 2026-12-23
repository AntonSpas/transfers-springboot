import { createSessionService } from '../auth/sessionService';
import { createApiClients } from './client';
import { createApiFetch } from './http';
import { fetchNotifications } from './notificationsApi';
import type { NotificationListParams } from './notifications';
import { createTokenStore } from './tokenStore';

/** Хранилище access-токена: единственное в приложении. */
export const tokenStore = createTokenStore();

const baseUrl = globalThis.location.origin;

/** Сессия: восстановление при старте, обновление токена, выход. */
export const session = createSessionService({ tokenStore, baseUrl });

// При 401 один общий refresh на все параллельные запросы, затем повтор запроса (см. sessionService.ts).
const apiFetch = createApiFetch({ tokenStore, onUnauthorized: session.handleUnauthorized });

/** Клиенты для экранов: `api.account.GET('/accounts')`, `api.transfer.POST('/transfers', ...)`. */
export const api = {
  ...createApiClients({ baseUrl, fetch: apiFetch }),
  notifications: {
    list: (params?: NotificationListParams) => fetchNotifications(apiFetch, baseUrl, params),
  },
};
