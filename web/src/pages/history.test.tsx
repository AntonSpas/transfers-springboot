import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { apiErrorResponse, createMockFetch, jsonText, emptyPage } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';

const account = (id: string, currency: string, balance: string) =>
  `{"id":"${id}","ownerId":"u1","currency":"${currency}","balance":${balance},"createdAt":"2026-12-20T10:00:00Z"}`;

const twoAccounts = `[${account('rub-1', 'RUB', '1000')},${account('usd-1', 'USD', '50')}]`;

const operation = (id: string, type = 'DEPOSIT', amount = '100') =>
  `{"id":"${id}","accountId":"rub-1","type":"${type}","amount":${amount},"balanceAfter":1000,"createdAt":"2026-12-20T12:00:00Z"}`;

const page = (items: string[], number: number, totalPages: number) =>
  `{"content":[${items.join(',')}],"page":${String(number)},"size":20,"totalElements":${String(items.length)},"totalPages":${String(totalPages)}}`;

type History = (accountId: string, page: number) => Response;

function backend(history: History, accounts = twoAccounts) {
  const mock = createMockFetch((r) => {
    const url = new URL(r.url);
    if (url.pathname === '/accounts') {
      return jsonText(accounts);
    }
    const match = /^\/accounts\/([^/]+)\/transactions$/.exec(url.pathname);
    if (match?.[1] !== undefined) {
      return history(match[1], Number(url.searchParams.get('page')));
    }
    if (new URL(r.url).pathname === '/transfers') {
      return emptyPage();
    }
    return jsonText('{}');
  });
  const historyRequests = () =>
    mock.requests
      .map((r) => new URL(r.url))
      .filter((u) => u.pathname.endsWith('/transactions'))
      .map((u) => `${u.pathname.split('/')[2] ?? ''}:${u.search}`);
  return { ...mock, historyRequests };
}

const text = (element: HTMLElement) => element.textContent.replace(/\s/g, ' ');
const rows = () => screen.getAllByRole('listitem').map(text);

describe('история операций', () => {
  it('по умолчанию рублёвый счёт: первая страница, названия, знаки, суммы', async () => {
    const mock = backend(() =>
      jsonText(
        page(
          [operation('o2', 'TRANSFER_DEBIT', '5050.00'), operation('o1', 'DEPOSIT', '20000')],
          0,
          1,
        ),
      ),
    );
    renderApp('/history?tab=operations', { fetchImpl: mock.fetchImpl });
    await screen.findAllByRole('listitem');
    expect(rows()[0]).toMatch(/^Перевод.*−5 050,00 ₽$/);
    expect(rows()[1]).toMatch(/^Пополнение.*\+20 000,00 ₽$/);
    expect(screen.getByRole('region', { name: /20 декабря/ })).toBeInTheDocument();
    expect(mock.historyRequests()).toEqual(['rub-1:?page=0&size=20']);
    expect(screen.queryByRole('button', { name: 'Показать ещё' })).not.toBeInTheDocument();
  });

  it('«Показать ещё» подгружает следующую страницу, повтор по id не задваивается', async () => {
    const user = userEvent.setup();
    const mock = backend((_id, number) =>
      number === 0
        ? jsonText(page([operation('o3'), operation('o2')], 0, 2))
        : jsonText(page([operation('o2'), operation('o1')], 1, 2)),
    );
    renderApp('/history?tab=operations', { fetchImpl: mock.fetchImpl });
    await user.click(await screen.findByRole('button', { name: 'Показать ещё' }));
    expect(await screen.findAllByRole('listitem')).toHaveLength(3);
    expect(mock.historyRequests()).toEqual(['rub-1:?page=0&size=20', 'rub-1:?page=1&size=20']);
    expect(screen.queryByRole('button', { name: 'Показать ещё' })).not.toBeInTheDocument();
  });

  it('ошибка следующей страницы: загруженное остаётся, повторное нажатие догружает', async () => {
    const user = userEvent.setup();
    let fail = true;
    const mock = backend((_id, number) => {
      if (number === 0) {
        return jsonText(page([operation('o2')], 0, 2));
      }
      if (fail) {
        fail = false;
        return apiErrorResponse(400, 'VALIDATION_FAILED');
      }
      return jsonText(page([operation('o1')], 1, 2));
    });
    renderApp('/history?tab=operations', { fetchImpl: mock.fetchImpl });
    await user.click(await screen.findByRole('button', { name: 'Показать ещё' }));
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.getAllByRole('listitem')).toHaveLength(1);
    await user.click(screen.getByRole('button', { name: 'Показать ещё' }));
    expect(await screen.findAllByRole('listitem')).toHaveLength(2);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('пустой счёт: сообщение, без кнопки подгрузки', async () => {
    const mock = backend(() => jsonText(page([], 0, 0)));
    renderApp('/history?tab=operations', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByText('По этому счёту операций пока нет.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Показать ещё' })).not.toBeInTheDocument();
  });

  it('смена счёта: запрос по другому счёту, суммы в его валюте, старые строки не остаются', async () => {
    const user = userEvent.setup();
    const mock = backend((id) =>
      jsonText(page([operation(`op-${id}`, 'DEPOSIT', id === 'rub-1' ? '111' : '222')], 0, 1)),
    );
    renderApp('/history?tab=operations', { fetchImpl: mock.fetchImpl });
    await screen.findAllByRole('listitem');
    await user.selectOptions(screen.getByLabelText('Счёт'), 'usd-1');
    expect(await screen.findByText(/222,00/)).toHaveTextContent('$');
    expect(screen.queryByText(/111,00/)).not.toBeInTheDocument();
    expect(mock.historyRequests().at(-1)).toBe('usd-1:?page=0&size=20');
    expect(screen.getByLabelText('Счёт')).toHaveValue('usd-1');
  });

  it('счёт берётся из ?account=', async () => {
    const mock = backend(() => jsonText(page([], 0, 0)));
    renderApp('/history?account=usd-1', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByLabelText('Счёт')).toHaveValue('usd-1');
  });

  it('на десктопе таблица с остатком', async () => {
    const mock = backend(() => jsonText(page([operation('o1', 'DEPOSIT', '100')], 0, 1)));
    renderApp('/history?tab=operations', { fetchImpl: mock.fetchImpl, width: 1280 });
    const table = await screen.findByRole('table');
    expect(
      within(table)
        .getAllByRole('columnheader')
        .map((h) => h.textContent),
    ).toEqual(['Операция', 'Дата', 'Остаток', 'Сумма']);
    const [, row] = within(table).getAllByRole('row');
    expect(row && text(row)).toMatch(/Пополнение.*20 декабря.*1 000,00 ₽.*\+100,00 ₽/);
  });

  it('ошибка первой страницы: текст без деталей сервера и «Повторить»', async () => {
    const user = userEvent.setup();
    let fail = true;
    const mock = backend(() => {
      if (fail) {
        fail = false;
        return apiErrorResponse(403, 'FORBIDDEN');
      }
      return jsonText(page([operation('o1')], 0, 1));
    });
    renderApp('/history?tab=operations', { fetchImpl: mock.fetchImpl });
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Этот счёт недоступен');
    expect(alert).not.toHaveTextContent('сообщение сервера');
    await user.click(screen.getByRole('button', { name: 'Повторить' }));
    expect(await screen.findAllByRole('listitem')).toHaveLength(1);
  });

  it('нет счетов: предлагает открыть и операции не запрашивает', async () => {
    const mock = backend(() => jsonText(page([], 0, 0)), '[]');
    renderApp('/history?tab=operations', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByRole('link', { name: 'Открыть счёт' })).toBeInTheDocument();
    expect(mock.historyRequests()).toEqual([]);
  });
});
