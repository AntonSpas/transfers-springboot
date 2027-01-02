import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { apiErrorResponse, createMockFetch, emptyPage, jsonText } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';

const account = (id: string) =>
  `{"id":"${id}","ownerId":"u1","currency":"RUB","balance":1000,"createdAt":"2026-12-20T10:00:00Z"}`;

function item(
  id: string,
  over: {
    from?: string;
    to?: string;
    status?: string;
    direction?: string;
    reason?: string;
    sender?: string;
    recipient?: string;
  } = {},
) {
  const {
    from = 'mine-1111',
    to = 'their-a1b2',
    status = 'COMPLETED',
    direction = 'OUTGOING',
    reason,
    sender,
    recipient,
  } = over;
  const names = `${sender ? `"senderName":"${sender}",` : ''}${recipient ? `"recipientName":"${recipient}",` : ''}`;
  return `{"id":"${id}","fromAccountId":"${from}","toAccountId":"${to}","amount":5000,"currency":"RUB","status":"${status}",${reason ? `"failureReason":"${reason}",` : ''}"direction":"${direction}",${names}"createdAt":"2026-12-20T12:00:00Z","updatedAt":"2026-12-20T12:00:00Z"}`;
}

const page = (items: string[], number = 0, total = items.length) =>
  jsonText(
    `{"content":[${items.join(',')}],"page":${String(number)},"size":20,"totalElements":${String(total)},"totalPages":${String(Math.ceil(total / 20))}}`,
  );

function backend(list: (query: URLSearchParams) => Response, accountsDown = false) {
  const mock = createMockFetch((r) => {
    const url = new URL(r.url);
    if (url.pathname === '/accounts') {
      return accountsDown
        ? apiErrorResponse(503, 'SERVICE_UNAVAILABLE')
        : jsonText(`[${account('mine-1111')},${account('mine-2222')}]`);
    }
    if (url.pathname === '/transfers') {
      return list(url.searchParams);
    }
    return emptyPage();
  });
  const queries = () =>
    mock.requests
      .map((r) => new URL(r.url))
      .filter((u) => u.pathname === '/transfers')
      .map((u) => u.searchParams);
  return { ...mock, queries };
}

const text = (element: HTMLElement) => element.textContent.replace(/\s/g, ' ');
const rows = () => screen.getAllByRole('listitem').map(text);

describe('история: переводы', () => {
  it('вкладка по умолчанию: контрагент по хвосту счёта, знаки и статусы', async () => {
    const mock = backend(() =>
      page([
        item('1'),
        item('2', { from: 'their-c3d4', to: 'mine-1111', direction: 'INCOMING' }),
        item('3', { to: 'mine-2222' }),
        item('4', { status: 'FAILED', reason: 'INSUFFICIENT_FUNDS' }),
        item('5', { status: 'PENDING' }),
        item('6', { status: 'REVERSED' }),
      ]),
    );
    renderApp('/history', { fetchImpl: mock.fetchImpl });
    await waitFor(() => {
      expect(rows()[2]).toContain('Между своими счетами');
    });
    const [out, incoming, own, failed, pending, reversed] = rows();
    expect(out).toContain('На счёт ·a1b2');
    expect(out).toContain('Выполнен');
    expect(out).toContain('−5 000,00 ₽');
    expect(incoming).toContain('Со счёта ·c3d4');
    expect(incoming).toContain('+5 000,00 ₽');
    expect(own).not.toContain('−');
    expect(failed).toContain('Недостаточно средств');
    expect(failed).toContain('Отклонён');
    expect(failed).not.toContain('−');
    expect(pending).toContain('В обработке');
    expect(reversed).toContain('Возвращён');
    const query = mock.queries()[0];
    expect(query?.toString()).toBe('direction=all&page=0&size=20');
  });

  it('с именами: получатель у исходящего, отправитель и «Входящий» у входящего', async () => {
    const names = { sender: 'Пётр С.', recipient: 'Анна П.' };
    const mock = backend(() =>
      page([
        item('1', names),
        item('2', { ...names, from: 'their-c3d4', to: 'mine-1111', direction: 'INCOMING' }),
        item('3', { ...names, to: 'mine-2222' }),
      ]),
    );
    renderApp('/history', { fetchImpl: mock.fetchImpl });
    await waitFor(() => {
      expect(rows()[2]).toContain('Между своими счетами');
    });
    const [out, incoming, own] = rows();
    expect(out).toContain('Анна П.');
    expect(out).not.toContain('Пётр С.');
    expect(out).not.toContain('Входящий');
    expect(incoming).toContain('Пётр С.');
    expect(incoming).not.toContain('Анна П.');
    expect(incoming).toContain('Входящий · ');
    expect(own).not.toContain('П.');
    expect(own).not.toContain('Входящий');
  });

  it('фильтры уходят в запрос, у входящих нет лишних статусов', async () => {
    const user = userEvent.setup();
    const mock = backend(() => page([item('1')]));
    renderApp('/history', { fetchImpl: mock.fetchImpl });
    await screen.findByRole('listitem');

    await user.selectOptions(screen.getByLabelText('Статус'), 'FAILED');
    await waitFor(() => {
      expect(mock.queries().at(-1)?.get('status')).toBe('FAILED');
    });

    await user.selectOptions(screen.getByLabelText('Период'), '7');
    await waitFor(() => {
      expect(mock.queries().at(-1)?.get('from')).not.toBeNull();
    });
    const from = Date.parse(mock.queries().at(-1)?.get('from') ?? '');
    expect(Math.abs(Date.now() - 7 * 86_400_000 - from)).toBeLessThan(60_000);

    await user.click(screen.getByRole('radio', { name: 'Входящие' }));
    await waitFor(() => {
      expect(mock.queries().at(-1)?.get('direction')).toBe('incoming');
    });
    expect(mock.queries().at(-1)?.get('status')).toBeNull();
    const statuses = within(screen.getByLabelText('Статус'))
      .getAllByRole('option')
      .map((o) => o.textContent);
    expect(statuses).toEqual(['Любой статус', 'Выполнен', 'Возвращён']);
  });

  it('незнакомые значения в адресе на сервер не уходят', async () => {
    const mock = backend(() => page([item('1')]));
    renderApp('/history?direction=sideways&status=HACK&period=8&page=-3', {
      fetchImpl: mock.fetchImpl,
    });
    await screen.findByRole('listitem');
    expect(mock.queries()[0]?.toString()).toBe('direction=all&page=0&size=20');
  });

  it('страницы: «Дальше», счётчик, смена фильтра возвращает на первую', async () => {
    const user = userEvent.setup();
    const mock = backend((q) => page([item(`p${q.get('page') ?? ''}`)], Number(q.get('page')), 21));
    renderApp('/history', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByRole('button', { name: 'Назад' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Дальше' }));
    await waitFor(() => {
      expect(screen.getByRole('navigation', { name: 'Страницы списка' })).toHaveTextContent(
        'Показано 21–21 из 21',
      );
    });
    expect(screen.getByRole('button', { name: 'Дальше' })).toBeDisabled();
    await user.selectOptions(screen.getByLabelText('Статус'), 'COMPLETED');
    await waitFor(() => {
      expect(mock.queries().at(-1)?.get('status')).toBe('COMPLETED');
    });
    expect(mock.queries().at(-1)?.get('page')).toBe('0');
  });

  it('пусто без фильтров и с фильтрами, «Сбросить фильтры»', async () => {
    const user = userEvent.setup();
    const mock = backend(() => page([]));
    renderApp('/history', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByText('Переводов пока нет.')).toBeInTheDocument();
    await user.click(screen.getByRole('radio', { name: 'Входящие' }));
    expect(await screen.findByText('По этим фильтрам переводов нет.')).toBeInTheDocument();
    expect(screen.getByText(/Старые входящие/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Сбросить фильтры' }));
    expect(await screen.findByText('Переводов пока нет.')).toBeInTheDocument();
  });

  it('INVALID_LIST_PARAMETER: сообщение и сброс; 503: «Повторить»', async () => {
    const user = userEvent.setup();
    let calls = 0;
    const mock = backend(() => {
      calls += 1;
      if (calls === 1) {
        return apiErrorResponse(400, 'INVALID_LIST_PARAMETER');
      }
      return calls === 2 ? apiErrorResponse(503, 'SERVICE_UNAVAILABLE') : page([item('1')]);
    });
    renderApp('/history?direction=outgoing', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByRole('alert')).toHaveTextContent('Сервер не принял фильтры');
    expect(screen.queryByText(/сообщение сервера/)).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Сбросить фильтры' }));
    await user.click(await screen.findByRole('button', { name: 'Повторить' }));
    expect(await screen.findByRole('listitem')).toBeInTheDocument();
  });

  it('account-service лежит: переводы всё равно показываются', async () => {
    const mock = backend(() => page([item('1')]), true);
    renderApp('/history', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByRole('listitem')).toHaveTextContent('На счёт ·a1b2');
  });

  it('десктоп: таблица с колонками макета', async () => {
    const mock = backend(() => page([item('1')]));
    renderApp('/history', { fetchImpl: mock.fetchImpl, width: 1280 });
    const table = await screen.findByRole('table');
    expect(
      within(table)
        .getAllByRole('columnheader')
        .map((c) => c.textContent),
    ).toEqual(['Контрагент', 'Дата', 'Статус', 'Сумма']);
  });

  it('переключение на операции счёта', async () => {
    const user = userEvent.setup();
    const mock = backend(() => page([item('1')]));
    renderApp('/history', { fetchImpl: mock.fetchImpl });
    await user.click(await screen.findByRole('radio', { name: 'Операции счёта' }));
    expect(await screen.findByLabelText('Счёт')).toBeInTheDocument();
  });
});

describe('главная: последние переводы', () => {
  it('пять последних и ссылка на весь список', async () => {
    const mock = backend(() => page([item('1')]));
    renderApp('/', { fetchImpl: mock.fetchImpl });
    const section = await screen.findByRole('region', { name: 'Последние переводы' });
    expect(await within(section).findByRole('listitem')).toHaveTextContent('На счёт ·a1b2');
    expect(within(section).getByRole('link', { name: 'Все переводы' })).toHaveAttribute(
      'href',
      '/history?tab=transfers',
    );
    expect(mock.queries()[0]?.toString()).toBe('direction=all&page=0&size=5');
  });

  it('ошибка списка не мешает счетам', async () => {
    const mock = backend(() => apiErrorResponse(503, 'SERVICE_UNAVAILABLE'));
    renderApp('/', { fetchImpl: mock.fetchImpl });
    const section = await screen.findByRole('region', { name: 'Последние переводы' });
    expect(await within(section).findByRole('alert')).toHaveTextContent('временно недоступен');
    expect(screen.getByRole('link', { name: '+ Открыть счёт' })).toBeInTheDocument();
  });
});
