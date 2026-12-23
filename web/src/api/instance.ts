import { createApiClients } from './client';
import { createApiFetch } from './http';
import { fetchNotifications } from './notificationsApi';
import type { NotificationListParams } from './notifications';
import { createTokenStore } from './tokenStore';

/** Хранилище access-токена: единственное в приложении. */
export const tokenStore = createTokenStore();

const baseUrl = globalThis.location.origin;
const apiFetch = createApiFetch({ tokenStore });

/** Клиенты для экранов: `api.account.GET('/accounts')`, `api.transfer.POST('/transfers', ...)`. */
export const api = {
  ...createApiClients({ baseUrl, fetch: apiFetch }),
  notifications: {
    list: (params?: NotificationListParams) => fetchNotifications(apiFetch, baseUrl, params),
  },
};
