import { focusManager } from '@tanstack/react-query';
import { act, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiErrorResponse, createMockFetch, emptyPage, jsonText } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';

const item = (id: string, message: string) =>
  `{"id":"${id}","type":"TRANSFER_SENT","message":"${message}","createdAt":"2026-12-20T12:00:00Z"}`;

const page = (items: string[], totalPages = 1) =>
  jsonText(
    `{"content":[${items.join(',')}],"page":0,"size":20,"totalElements":${String(items.length)},"totalPages":${String(totalPages)}}`,
  );

/** `list` получает номер запроса с 1 и параметры адреса. */
function backend(list: (call: number, query: URLSearchParams) => Response) {
  let calls = 0;
  const mock = createMockFetch((r) => {
    const url = new URL(r.url);
    if (url.pathname === '/notifications') {
      calls += 1;
      return list(calls, url.searchParams);
    }
    return emptyPage();
  });
  const queries = () =>
    mock.requests
      .map((r) => new URL(r.url))
      .filter((u) => u.pathname === '/notifications')
      .map((u) => u.search);
  return { ...mock, queries };
}

const open = (mock: ReturnType<typeof backend>, path = '/notifications') =>
  renderApp(path, { fetchImpl: mock.fetchImpl });

const wait = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

afterEach(() => {
  vi.useRealTimers();
  focusManager.setFocused(undefined);
});

describe('уведомления', () => {
  it('текст с бэкенда как есть, дата по-русски', async () => {
    const mock = backend(() => page([item('1', 'Вам поступил перевод 5000.00 RUB')]));
    open(mock);
    const row = await screen.findByRole('listitem');
    expect(row).toHaveTextContent('Вам поступил перевод 5000.00 RUB');
    expect(row).toHaveTextContent('20 декабря');
    expect(mock.queries()).toEqual(['?page=0&size=20']);
    expect(screen.queryByRole('navigation', { name: 'Страницы списка' })).not.toBeInTheDocument();
  });

  it('пусто', async () => {
    open(backend(() => page([], 0)));
    expect(await screen.findByText('Уведомлений пока нет.')).toBeInTheDocument();
  });

  it('страницы: «Старее» и «Новее»', async () => {
    const user = userEvent.setup();
    const mock = backend((_call, q) => page([item(q.get('page') ?? '', 'x')], 2));
    open(mock);
    expect(await screen.findByRole('button', { name: 'Новее' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Старее' }));
    await vi.waitFor(() => {
      expect(screen.getByRole('button', { name: 'Старее' })).toBeDisabled();
    });
    expect(mock.queries().at(-1)).toBe('?page=1&size=20');
  });

  it('первая ошибка: текст по коду и «Повторить»', async () => {
    const user = userEvent.setup();
    const mock = backend((call) =>
      call === 1 ? apiErrorResponse(503, 'SERVICE_UNAVAILABLE') : page([item('1', 'готово')]),
    );
    open(mock);
    expect(await screen.findByRole('alert')).not.toHaveTextContent('сообщение сервера');
    await user.click(screen.getByRole('button', { name: 'Повторить' }));
    expect(await screen.findByRole('listitem')).toHaveTextContent('готово');
  });

  it('обновляется по таймеру; сбой обновления не стирает список', async () => {
    vi.useFakeTimers();
    const mock = backend((call) => {
      if (call === 2) {
        return apiErrorResponse(503, 'SERVICE_UNAVAILABLE');
      }
      return page(call === 1 ? [item('1', 'первое')] : [item('2', 'второе'), item('1', 'первое')]);
    });
    open(mock);
    await wait(100);
    expect(screen.getAllByRole('listitem')).toHaveLength(1);
    await wait(15_000);
    expect(mock.queries()).toHaveLength(2);
    expect(screen.getByText(/Не получается обновить/)).toBeInTheDocument();
    expect(screen.getAllByRole('listitem')).toHaveLength(1);
    await wait(15_000);
    expect(screen.getAllByRole('listitem')).toHaveLength(2);
    expect(screen.queryByText(/Не получается обновить/)).not.toBeInTheDocument();
  });

  it('в неактивной вкладке таймер стоит, при возвращении список читается сразу', async () => {
    vi.useFakeTimers();
    const mock = backend(() => page([item('1', 'x')]));
    open(mock);
    await wait(100);
    act(() => {
      focusManager.setFocused(false);
    });
    await wait(60_000);
    expect(mock.queries()).toHaveLength(1);
    act(() => {
      focusManager.setFocused(true);
    });
    await wait(100);
    expect(mock.queries()).toHaveLength(2);
  });

  it('уход со страницы останавливает таймер', async () => {
    vi.useFakeTimers();
    const mock = backend(() => page([item('1', 'x')]));
    const { unmount } = open(mock);
    await wait(100);
    unmount();
    await wait(60_000);
    expect(mock.queries()).toHaveLength(1);
  });
});
