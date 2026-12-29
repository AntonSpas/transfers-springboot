import { focusManager } from '@tanstack/react-query';
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiErrorResponse, createMockFetch, jsonText, emptyPage } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';
import { pollDelay } from '../transfer/useTransferStatus';

const account =
  '{"id":"rub-1","ownerId":"u1","currency":"RUB","balance":10000,"createdAt":"2026-12-20T10:00:00Z"}';

const transfer = (status: string, extra = '') =>
  `{"id":"t1","fromAccountId":"rub-1","toAccountId":"other","amount":5000,"currency":"RUB","status":"${status}","createdAt":"2026-12-25T10:00:00Z","updatedAt":"2026-12-25T10:00:00Z"${extra}}`;

const pending = () => jsonText(transfer('PENDING'));
const completed = () => jsonText(transfer('COMPLETED', ',"fee":50.00'));

/** `check` отвечает на `GET /transfers/t1`, получая номер запроса с 1. */
function backend(check: (call: number) => Response, down = false) {
  let calls = 0;
  // account-service: его остановка ломает `GET /accounts`, а переводы отвечают.
  const accountService = { down: false };
  const mock = createMockFetch((r) => {
    const url = new URL(r.url);
    if (url.pathname === '/accounts') {
      if (accountService.down) {
        return apiErrorResponse(503, 'SERVICE_UNAVAILABLE');
      }
      return jsonText(`[${account}]`);
    }
    if (url.pathname === '/accounts/lookup') {
      return jsonText('{"accountId":"other","currency":"RUB"}');
    }
    if (url.pathname === '/transfers' && r.method === 'POST') {
      accountService.down = down;
      return jsonText(transfer('PENDING'), 202);
    }
    if (url.pathname === '/transfers/t1') {
      calls += 1;
      return check(calls);
    }
    if (url.pathname.endsWith('/transactions')) {
      return jsonText('{"content":[],"page":0,"size":20,"totalElements":0,"totalPages":0}');
    }
    if (new URL(r.url).pathname === '/transfers') {
      return emptyPage();
    }
    return jsonText('{}');
  });
  return { ...mock, accountService, checks: () => calls };
}

const wait = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

/** Заполняет форму на настоящих таймерах, отправляет уже на поддельных: ими управляется опрос. */
async function send(check: (call: number) => Response, down = false) {
  const user = userEvent.setup();
  const mock = backend(check, down);
  const app = renderApp('/transfer', { fetchImpl: mock.fetchImpl });
  await user.type(await screen.findByLabelText('Почта получателя'), 'maria@example.com');
  await user.type(screen.getByLabelText('Сумма, ₽'), '5000');
  await waitFor(
    () => {
      expect(screen.getByRole('status', { name: 'Поиск получателя' })).toHaveTextContent(
        'Счёт найден',
      );
    },
    { timeout: 3000 },
  );
  vi.useFakeTimers();
  fireEvent.submit(screen.getByRole('button', { name: /^Отправить/ }).closest('form') as Element);
  await wait(10);
  expect(screen.getByRole('heading', { name: 'Перевод в обработке' })).toBeInTheDocument();
  return { mock, ...app };
}

const title = () => screen.getByRole('heading', { level: 2 }).textContent;

afterEach(() => {
  vi.useRealTimers();
});

describe('перевод в обработке: опрос статуса', () => {
  it('паузы растут до 10 секунд', () => {
    expect([0, 1, 2, 3, 4, 9].map(pollDelay)).toEqual([1000, 2000, 4000, 8000, 10000, 10000]);
  });

  it('первый запрос через секунду, COMPLETED прекращает опрос и обновляет счета', async () => {
    const { mock } = await send((call) => (call < 3 ? pending() : completed()));
    const accountRequests = () =>
      mock.requests.filter((r) => new URL(r.url).pathname === '/accounts').length;
    await wait(900);
    expect(mock.checks()).toBe(0);
    await wait(200);
    expect(mock.checks()).toBe(1);
    const before = accountRequests();
    expect(title()).toBe('Перевод в обработке');
    await wait(2000 + 4000 + 100);
    expect(mock.checks()).toBe(3);
    expect(title()).toBe('Перевод выполнен');
    expect(accountRequests()).toBe(before + 1); // балансы перечитаны после итога
    expect(screen.getByRole('link', { name: 'Готово' })).toBeInTheDocument();
    await wait(60_000);
    expect(mock.checks()).toBe(3);
  });

  it('FAILED, узнанный опросом: причина, а форма остаётся заполненной', async () => {
    await send(() => jsonText(transfer('FAILED', ',"failureReason":"INSUFFICIENT_FUNDS"')));
    await wait(1100);
    expect(title()).toBe('Перевод не выполнен');
    expect(screen.getByText(/не хватает денег/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Изменить и повторить' }));
    expect(screen.getByLabelText('Сумма, ₽')).toHaveValue('5000');
  });

  it('через две минуты опрос кончается и текст меняется', async () => {
    const { mock } = await send(pending);
    await wait(119_000);
    expect(screen.queryByText(/дольше обычного/)).not.toBeInTheDocument();
    await wait(2000);
    expect(screen.getByText(/дольше обычного/)).toBeInTheDocument();
    const total = mock.checks();
    // 1, 2, 4, 8 секунд и дальше по 10: 14 запросов за две минуты
    expect(total).toBe(14);
    await wait(60_000);
    expect(mock.checks()).toBe(total);
  });

  it('после двух минут возвращение во вкладку проверяет статус ещё раз', async () => {
    const { mock } = await send((call) => (call <= 14 ? pending() : completed()));
    await wait(121_000);
    await wait(30_000);
    expect(mock.checks()).toBe(14);
    await act(async () => {
      focusManager.setFocused(false);
      focusManager.setFocused(true);
      await vi.advanceTimersByTimeAsync(100);
    });
    expect(title()).toBe('Перевод выполнен');
    focusManager.setFocused(undefined);
  });

  it('account-service лежит: счета не читаются, но экран остаётся и опрос идёт', async () => {
    const { mock } = await send((call) => (call < 4 ? pending() : completed()), true);
    // чтение счетов повторяется и окончательно падает
    await wait(8000);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(title()).toBe('Перевод в обработке');
    mock.accountService.down = false;
    await wait(8000);
    expect(mock.checks()).toBe(4);
    expect(title()).toBe('Перевод выполнен');
  });

  it('сбой проверки не останавливает опрос', async () => {
    const { mock } = await send((call) =>
      call === 1 ? apiErrorResponse(503, 'SERVICE_UNAVAILABLE') : completed(),
    );
    await wait(1100);
    expect(screen.getByText(/Не получается проверить статус/)).toBeInTheDocument();
    await wait(2100);
    expect(mock.checks()).toBe(2);
    expect(title()).toBe('Перевод выполнен');
  });

  it('404: дальше не спрашиваем', async () => {
    const { mock } = await send(() => apiErrorResponse(404, 'TRANSFER_NOT_FOUND'));
    await wait(30_000);
    expect(mock.checks()).toBe(1);
    expect(screen.getByText(/дольше обычного/)).toBeInTheDocument();
  });

  it('уход со страницы прекращает опрос', async () => {
    const { mock } = await send(pending);
    await wait(1100);
    fireEvent.click(screen.getByRole('link', { name: 'К списку переводов' }));
    await wait(60_000);
    expect(mock.checks()).toBe(1);
  });
});
