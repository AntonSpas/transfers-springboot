import { act, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { accountsQueryKey } from '../api/accounts';
import { apiErrorResponse, createMockFetch, jsonText } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';

const account =
  '{"id":"rub-1","ownerId":"u1","currency":"RUB","balance":1000,"createdAt":"2026-12-20T10:00:00Z"}';

/** Счета читаются, пока `down` не включён; остальное отвечает пустыми списками. */
function backend() {
  const state = { down: false, failed: 0 };
  const mock = createMockFetch((r) => {
    const { pathname } = new URL(r.url);
    if (pathname === '/accounts') {
      if (state.down) {
        state.failed += 1;
        return apiErrorResponse(503, 'SERVICE_UNAVAILABLE');
      }
      return jsonText(`[${account}]`);
    }
    return jsonText('{"content":[],"page":0,"size":20,"totalElements":0,"totalPages":0}');
  });
  return { ...mock, state };
}

describe('сбой повторного чтения счетов не убирает показанные данные', () => {
  it.each([
    ['главная', '/', () => screen.findByRole('link', { name: '+ Открыть счёт' })],
    ['история', '/history?tab=operations', () => screen.findByLabelText('Счёт')],
    ['пополнение', '/deposit', () => screen.findByLabelText('Сумма, ₽')],
  ])('%s', async (_name, path, content) => {
    const mock = backend();
    const { queryClient } = renderApp(path, { fetchImpl: mock.fetchImpl });
    await content();
    mock.state.down = true;
    await act(async () => {
      await queryClient.invalidateQueries({ queryKey: accountsQueryKey });
      // TanStack Query сообщает компонентам об изменении отложенно: даём экрану перерисоваться.
      await new Promise((resolve) => setTimeout(resolve, 50));
    });
    expect(mock.state.failed).toBeGreaterThan(0);
    expect(queryClient.getQueryState(accountsQueryKey)?.status).toBe('error');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    await expect(content()).resolves.toBeInTheDocument();
  });
});
