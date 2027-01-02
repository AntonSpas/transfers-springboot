import { focusManager } from '@tanstack/react-query';
import { act, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createMockFetch, emptyPage, jsonText } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';

afterEach(() => {
  vi.useRealTimers();
  focusManager.setFocused(undefined);
});

const wait = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

/** Баланс растёт с каждым чтением счетов: так видно, что на экране свежие данные. */
function open(path: string) {
  vi.useFakeTimers();
  let reads = 0;
  const mock = createMockFetch((r) => {
    const { pathname } = new URL(r.url);
    if (pathname === '/accounts') {
      reads += 1;
      return jsonText(
        `[{"id":"rub-1","ownerId":"u1","currency":"RUB","balance":${String(reads)}00,"createdAt":"2026-12-20T10:00:00Z"}]`,
      );
    }
    if (pathname === '/transfers') {
      return emptyPage();
    }
    if (pathname.endsWith('/transactions')) {
      return jsonText('{"content":[],"nextCursor":null}');
    }
    return jsonText('{}');
  });
  // Ширина телефона: на десктоп-главной форма перевода читает тот же кэш счетов и при staleTime 0 (как в
  // тестовом клиенте) добавляет свой запрос при появлении.
  renderApp(path, { fetchImpl: mock.fetchImpl, width: 390 });
  const count = (suffix: string) =>
    mock.requests.filter((r) => new URL(r.url).pathname.endsWith(suffix)).length;
  return { count };
}

describe('автообновление', () => {
  it('главная перечитывает счета и переводы по таймеру', async () => {
    const { count } = open('/');
    await wait(100);
    expect(screen.getByRole('main')).toHaveTextContent('100,00');
    await wait(15_000);
    expect(count('/accounts')).toBe(2);
    expect(count('/transfers')).toBe(2);
    expect(screen.getByRole('main')).toHaveTextContent('200,00');
  });

  it('в неактивной вкладке не опрашивает, при возвращении читает сразу', async () => {
    const { count } = open('/');
    await wait(100);
    act(() => {
      focusManager.setFocused(false);
    });
    await wait(60_000);
    expect(count('/transfers')).toBe(1);
    act(() => {
      focusManager.setFocused(true);
    });
    await wait(100);
    expect(count('/transfers')).toBe(2);
    expect(count('/accounts')).toBe(2);
  });

  it.each([
    ['/history?tab=transfers', '/transfers'],
    ['/history?tab=operations', '/transactions'],
  ])('история %s обновляется по таймеру', async (path, endpoint) => {
    const { count } = open(path);
    await wait(100);
    expect(count(endpoint)).toBe(1);
    await wait(15_000);
    expect(count(endpoint)).toBe(2);
  });
});
