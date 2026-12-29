import { describe, expect, it } from 'vitest';
import { createMockFetch, jsonText } from '../test/mockFetch';
import { createApiFetch } from './http';
import { fetchNotifications } from './notificationsApi';
import { createTokenStore } from './tokenStore';

describe('fetchNotifications', () => {
  it('запрашивает страницу с токеном и возвращает тело как есть', async () => {
    const tokenStore = createTokenStore();
    tokenStore.set('test-token');
    const body =
      '{"content":[{"id":"n1","type":"TRANSFER_SENT","message":"Вы отправили 10,00 ₽","createdAt":"2026-12-22T10:00:00Z"}],"page":0,"size":20,"totalElements":1,"totalPages":1}';
    const { fetchImpl, requests } = createMockFetch(() => jsonText(body));
    const page = await fetchNotifications(
      createApiFetch({ tokenStore, fetchImpl }),
      'http://localhost',
      {
        page: 2,
        size: 50,
      },
    );
    expect(requests[0]?.url).toBe('http://localhost/notifications?page=2&size=50');
    expect(requests[0]?.headers.get('Authorization')).toBe('Bearer test-token');
    expect(requests[0]?.headers.get('Accept')).toBe('application/json');
    expect(page.content[0]?.message).toBe('Вы отправили 10,00 ₽');
    expect(page.totalPages).toBe(1);
  });

  it('без параметров не добавляет строку запроса', async () => {
    const { fetchImpl, requests } = createMockFetch(() =>
      jsonText('{"content":[],"page":0,"size":20,"totalElements":0,"totalPages":0}'),
    );
    await fetchNotifications(
      createApiFetch({ tokenStore: createTokenStore(), fetchImpl }),
      'http://localhost',
    );
    expect(requests[0]?.url).toBe('http://localhost/notifications');
  });
});
