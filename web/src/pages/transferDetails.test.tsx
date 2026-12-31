import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { apiErrorResponse, createMockFetch, emptyPage, jsonText } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';
import { isReversalOffered } from '../transfer/reversal';

const account =
  '{"id":"mine-1111","ownerId":"u1","currency":"RUB","balance":1000,"createdAt":"2026-12-20T10:00:00Z"}';

const hoursAgo = (h: number) => new Date(Date.now() - h * 3_600_000).toISOString();

function transfer(status = 'COMPLETED', ageHours = 1, extra = '') {
  return `{"id":"t1","fromAccountId":"mine-1111","toAccountId":"their-a1b2","amount":5000,"fee":50.00,"currency":"RUB","status":"${status}","createdAt":"${hoursAgo(ageHours)}","updatedAt":"${hoursAgo(ageHours)}"${extra}}`;
}

/** `reverse` отвечает на возврат; после успеха `GET` начинает отдавать REVERSED. */
function backend(
  get: () => Response = () => jsonText(transfer()),
  reverse: (call: number) => Response | Promise<Response> = () =>
    jsonText(transfer('REVERSED'), 201),
) {
  let calls = 0;
  let reversed = false;
  const mock = createMockFetch(async (r) => {
    const { pathname } = new URL(r.url);
    if (pathname === '/accounts') {
      return jsonText(`[${account}]`);
    }
    if (pathname === '/transfers/t1/reversal') {
      calls += 1;
      const response = await reverse(calls);
      reversed = response.ok;
      return response;
    }
    if (pathname === '/transfers/t1') {
      return reversed ? jsonText(transfer('REVERSED')) : get();
    }
    return emptyPage();
  });
  const reversals = () => mock.requests.filter((r) => r.url.endsWith('/reversal'));
  return { ...mock, reversals };
}

const open = (mock: ReturnType<typeof backend>) =>
  renderApp('/history/transfers/t1', { fetchImpl: mock.fetchImpl });

const rows = () => document.querySelector('dl')?.textContent.replace(/\s/g, ' ') ?? '';

async function confirmReversal(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: 'Вернуть перевод' }));
  const dialog = await screen.findByRole('dialog', { name: 'Вернуть перевод?' });
  await user.click(within(dialog).getByRole('button', { name: 'Да, вернуть' }));
}

describe('правило показа кнопки возврата', () => {
  const now = Date.parse('2026-12-26T12:00:00Z');
  it.each([
    ['COMPLETED', '2026-12-25T12:00:01Z', true],
    ['COMPLETED', '2026-12-25T12:00:00Z', false],
    ['PENDING', '2026-12-26T11:00:00Z', false],
    ['FAILED', '2026-12-26T11:00:00Z', false],
    ['REVERSED', '2026-12-26T11:00:00Z', false],
  ])('%s, проведён %s: %s', (status, updatedAt, expected) => {
    expect(isReversalOffered({ status, updatedAt }, now)).toBe(expected);
  });
});

describe('детали перевода', () => {
  it('поля по макету: счета, комиссия, списано', async () => {
    open(backend());
    expect(await screen.findByRole('button', { name: 'Вернуть перевод' })).toBeInTheDocument();
    await waitFor(() => {
      expect(rows()).toContain('Со счётаРубли');
    });
    expect(rows()).toContain('КомуСчёт ·a1b2');
    expect(rows()).toContain('Комиссия50,00 ₽');
    expect(rows()).toContain('Списано5 050,00 ₽');
  });

  it('«Кому» показывает имя получателя, если оно есть', async () => {
    open(backend(() => jsonText(transfer('COMPLETED', 1, ',"recipientName":"Анна П."'))));
    await waitFor(() => {
      expect(rows()).toContain('КомуАнна П.');
    });
  });

  it('перевод себе подписан названием своего счёта, а не своим именем', async () => {
    const own = transfer('COMPLETED', 1, ',"recipientName":"Анна П."').replace(
      'their-a1b2',
      'mine-1111',
    );
    open(backend(() => jsonText(own)));
    await waitFor(() => {
      expect(rows()).toContain('КомуРубли');
    });
    expect(rows()).not.toContain('Анна П.');
  });

  it('срок возврата берётся из ответа сервера, а не из «24 часов»', async () => {
    const later = new Date(Date.now() + 3_600_000).toISOString();
    open(backend(() => jsonText(transfer('COMPLETED', 25, `,"reversibleUntil":"${later}"`))));
    expect(await screen.findByRole('button', { name: 'Вернуть перевод' })).toBeInTheDocument();
    expect(screen.getByText(/Вернуть можно до:/)).toBeInTheDocument();
  });

  it('срок сервера прошёл: кнопки нет, даже если перевод свежий', async () => {
    const passed = new Date(Date.now() - 1000).toISOString();
    open(backend(() => jsonText(transfer('COMPLETED', 1, `,"reversibleUntil":"${passed}"`))));
    await screen.findByText('Кому');
    expect(screen.queryByRole('button', { name: 'Вернуть перевод' })).not.toBeInTheDocument();
  });

  it.each([
    ['старше суток', transfer('COMPLETED', 25)],
    ['в обработке', transfer('PENDING')],
    ['отклонён', transfer('FAILED', 1, ',"failureReason":"INSUFFICIENT_FUNDS"')],
    ['уже возвращён', transfer('REVERSED')],
  ])('кнопки возврата нет: %s', async (_name, body) => {
    open(backend(() => jsonText(body)));
    await screen.findByText('Кому');
    expect(screen.queryByRole('button', { name: 'Вернуть перевод' })).not.toBeInTheDocument();
  });

  it.each([403, 404])('%i: «не найден или недоступен»', async (status) => {
    open(backend(() => apiErrorResponse(status, 'FORBIDDEN')));
    expect(await screen.findByRole('alert')).toHaveTextContent('не найден или недоступен');
  });
});

describe('возврат', () => {
  it('сначала подтверждение; «Отмена» ничего не отправляет', async () => {
    const user = userEvent.setup();
    const mock = backend();
    open(mock);
    await user.click(await screen.findByRole('button', { name: 'Вернуть перевод' }));
    expect(mock.reversals()).toHaveLength(0);
    await user.click(await screen.findByRole('button', { name: 'Отмена' }));
    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    });
    expect(mock.reversals()).toHaveLength(0);
  });

  it('201: статус «Возвращён», кнопки больше нет', async () => {
    const user = userEvent.setup();
    const mock = backend();
    open(mock);
    await confirmReversal(user);
    expect(await screen.findByText(/вернулись на ваш счёт/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Вернуть перевод' })).not.toBeInTheDocument();
    expect(mock.reversals()).toHaveLength(1);
    expect(mock.reversals()[0]?.method).toBe('POST');
  });

  it('двойное нажатие отправляет один запрос', async () => {
    const user = userEvent.setup();
    let answer: (r: Response) => void = () => undefined;
    const mock = backend(
      undefined,
      () =>
        new Promise<Response>((resolve) => {
          answer = resolve;
        }),
    );
    open(mock);
    await user.click(await screen.findByRole('button', { name: 'Вернуть перевод' }));
    const yes = await screen.findByRole('button', { name: 'Да, вернуть' });
    // Два нажатия в одном тике: экран не успевает перерисоваться и заблокировать кнопку.
    act(() => {
      yes.click();
      yes.click();
    });
    await waitFor(() => {
      expect(mock.reversals().length).toBeGreaterThan(0);
    });
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(mock.reversals()).toHaveLength(1);
    answer(jsonText(transfer('REVERSED'), 201));
    expect(await screen.findByText(/вернулись на ваш счёт/)).toBeInTheDocument();
  });

  it.each([
    [409, 'REVERSAL_INSUFFICIENT_FUNDS', 'У получателя уже недостаточно денег'],
    [409, 'REVERSAL_WINDOW_EXPIRED', 'Срок возврата истёк'],
    [409, 'TRANSFER_NOT_REVERSIBLE', 'уже нельзя вернуть'],
    [503, 'ACCOUNT_SERVICE_UNAVAILABLE', 'Повторное нажатие безопасно'],
    [502, 'UPSTREAM_ERROR', 'Повторное нажатие безопасно'],
  ])('%i %s: текст по коду', async (status, code, expected) => {
    const user = userEvent.setup();
    open(backend(undefined, () => apiErrorResponse(status, code)));
    await confirmReversal(user);
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(expected);
    expect(alert).not.toHaveTextContent('сообщение сервера');
  });
});

describe('переходы к деталям', () => {
  const item = (id: string, direction: string) =>
    `{"id":"${id}","fromAccountId":"their-c3d4","toAccountId":"their-a1b2","amount":1,"currency":"RUB","status":"COMPLETED","direction":"${direction}","createdAt":"2026-12-20T12:00:00Z","updatedAt":"2026-12-20T12:00:00Z"}`;
  const page = (items: string[]) =>
    jsonText(
      `{"content":[${items.join(',')}],"page":0,"size":20,"totalElements":${String(items.length)},"totalPages":1}`,
    );

  it('из списка открывается только исходящий', async () => {
    const mock = createMockFetch((r) =>
      new URL(r.url).pathname === '/transfers'
        ? page([item('out', 'OUTGOING'), item('in', 'INCOMING')])
        : jsonText('[]'),
    );
    renderApp('/history', { fetchImpl: mock.fetchImpl });
    const [out, incoming] = await screen.findAllByRole('listitem');
    expect(within(out as HTMLElement).getByRole('link')).toHaveAttribute(
      'href',
      '/history/transfers/out',
    );
    expect(within(incoming as HTMLElement).queryByRole('link')).not.toBeInTheDocument();
  });

  it('из операций счёта открываются списание и возврат отправителю', async () => {
    const op = (id: string, type: string) =>
      `{"id":"${id}","accountId":"mine-1111","type":"${type}","amount":1,"balanceAfter":1,"transferId":"tr-${id}","createdAt":"2026-12-20T12:00:00Z"}`;
    const mock = createMockFetch((r) =>
      new URL(r.url).pathname === '/accounts'
        ? jsonText(`[${account}]`)
        : page([
            op('1', 'TRANSFER_DEBIT'),
            op('2', 'TRANSFER_CREDIT'),
            op('3', 'REVERSAL_CREDIT'),
            op('4', 'REVERSAL_DEBIT'),
          ]),
    );
    renderApp('/history?tab=operations', { fetchImpl: mock.fetchImpl });
    const list = await screen.findAllByRole('listitem');
    expect(list.map((li) => within(li).queryByRole('link')?.getAttribute('href') ?? null)).toEqual([
      '/history/transfers/tr-1',
      null,
      '/history/transfers/tr-3',
      null,
    ]);
  });
});
