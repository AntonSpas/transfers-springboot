import type { ProxyOptions } from 'vite';

/**
 * Прокси Vite к бэкенду. Адреса в браузере совпадают с адресами бэкенда (без префикса сервиса и без /api):
 * cookie обновления сессии выдаётся с `Path=/auth`, и браузер отправит её только на /auth/....
 * CORS при этом не нужен: для браузера всё это один источник (localhost:5173).
 */
export interface ProxyEnv {
  DEV_PROXY_ACCOUNT_URL?: string;
  DEV_PROXY_TRANSFER_URL?: string;
  DEV_PROXY_NOTIFICATION_URL?: string;
}

export const DEFAULT_TARGETS = {
  account: 'http://localhost:8081',
  transfer: 'http://localhost:8082',
  notification: 'http://localhost:8083',
} as const;

/** Адрес из переменной окружения или значение по умолчанию; пустая строка считается «не задано». */
function pick(value: string | undefined, fallback: string): string {
  const trimmed = value?.trim();
  return trimmed === undefined || trimmed === '' ? fallback : trimmed.replace(/\/+$/, '');
}

/**
 * Адреса `/notifications` и `/accounts/new` есть и в API, и среди экранов приложения. Переход по адресу
 * в браузере (обновление страницы, открытие по ссылке) просит text/html: такой запрос отдаём приложению,
 * а запросы данных (fetch) идут в бэкенд.
 */
export function bypassPageNavigation(req: {
  headers: { accept?: string | string[] | undefined };
}): string | undefined {
  const accept = req.headers.accept;
  const value = Array.isArray(accept) ? accept.join(',') : (accept ?? '');
  return value.includes('text/html') ? '/index.html' : undefined;
}

export function createProxy(env: ProxyEnv = {}): Record<string, ProxyOptions> {
  const account = pick(env.DEV_PROXY_ACCOUNT_URL, DEFAULT_TARGETS.account);
  const transfer = pick(env.DEV_PROXY_TRANSFER_URL, DEFAULT_TARGETS.transfer);
  const notification = pick(env.DEV_PROXY_NOTIFICATION_URL, DEFAULT_TARGETS.notification);

  // changeOrigin остаётся выключенным: бэкенд видит исходный Host (localhost:5173) и заголовок Origin
  // того же источника, поэтому он не считает запрос междоменным.
  const route = (target: string): ProxyOptions => ({
    target,
    changeOrigin: false,
    bypass: bypassPageNavigation,
  });

  return {
    '/auth': route(account),
    '/accounts': route(account),
    '/transfers': route(transfer),
    '/notifications': route(notification),
  };
}
