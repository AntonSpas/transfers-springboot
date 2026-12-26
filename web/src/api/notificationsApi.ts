import type { NotificationListParams, NotificationPage } from './notifications';

/**
 * `GET /notifications`. У notification-service нет схемы OpenAPI, поэтому запрос написан вручную.
 * Ответ приводится к типу без проверки формы: проверять нечем, формат закреплён тестом бэкенда.
 */
export async function fetchNotifications(
  apiFetch: (request: Request) => Promise<Response>,
  baseUrl: string,
  params: NotificationListParams = {},
): Promise<NotificationPage> {
  const url = new URL('/notifications', baseUrl);
  if (params.page !== undefined) {
    url.searchParams.set('page', String(params.page));
  }
  if (params.size !== undefined) {
    url.searchParams.set('size', String(params.size));
  }
  const response = await apiFetch(new Request(url, { method: 'GET' }));
  const body: unknown = await response.json();
  return body as NotificationPage;
}
