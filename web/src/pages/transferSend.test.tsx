import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { accountsQueryKey } from '../api/accounts';
import { apiErrorResponse, createMockFetch, jsonText, emptyPage } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';

const account = (id: string, balance: string) =>
  `{"id":"${id}","ownerId":"u1","currency":"RUB","balance":${balance},"createdAt":"2026-12-20T10:00:00Z"}`;

const transfer = (status: string, extra = '', amount = '5000') =>
  `{"id":"t1","fromAccountId":"rub-1","toAccountId":"other","amount":${amount},"currency":"RUB","status":"${status}","createdAt":"2026-12-25T10:00:00Z","updatedAt":"2026-12-25T10:00:00Z"${extra}}`;

const completed = (status = 201) => jsonText(transfer('COMPLETED', ',"fee":50.00'), status);

const wait = { timeout: 3000 };

/** `send` получает номер попытки, начиная с 1. Баланс можно менять по ходу теста. */
function backend(send: (call: number) => Response | Promise<Response>, name?: string) {
  let calls = 0;
  const state = { balance: '10000' };
  const mock = createMockFetch((r) => {
    const url = new URL(r.url);
    if (url.pathname === '/accounts') {
      return jsonText(`[${account('rub-1', state.balance)}]`);
    }
    if (url.pathname === '/accounts/lookup') {
      return jsonText(JSON.stringify({ accountId: 'other', currency: 'RUB', recipientName: name }));
    }
    if (url.pathname === '/transfers' && r.method === 'POST') {
      calls += 1;
      return send(calls);
    }
    if (new URL(r.url).pathname === '/transfers') {
      return emptyPage();
    }
    return jsonText('{}');
  });
  const posts = () => mock.requests.filter((r) => r.method === 'POST');
  const keys = () => posts().map((r) => r.headers.get('Idempotency-Key'));
  return { ...mock, state, posts, keys };
}

const submit = () => screen.getByRole('button', { name: /^Отправить/ });
const text = (node: HTMLElement) => node.textContent.replace(/\s/g, ' ');

async function fill(user: ReturnType<typeof userEvent.setup>, amount = '5000') {
  await user.type(await screen.findByLabelText('Почта получателя'), 'Maria@Example.com');
  await user.type(screen.getByLabelText('Сумма, ₽'), amount);
  await waitFor(() => {
    expect(screen.getByRole('status', { name: 'Поиск получателя' })).toHaveTextContent(
      'Счёт найден',
    );
  }, wait);
}

async function setup(send: Parameters<typeof backend>[0], amount?: string) {
  const user = userEvent.setup();
  const mock = backend(send);
  const app = renderApp('/transfer', { fetchImpl: mock.fetchImpl });
  await fill(user, amount);
  return { user, mock, ...app };
}

const resultOf = (title: string) =>
  screen.findByRole('heading', { name: title }).then((h) => h.parentElement as HTMLElement);

describe('перевод: отправка', () => {
  it('201: тело и ключ по контракту, экран «Перевод выполнен» с комиссией', async () => {
    const { user, mock, queryClient } = await setup(() => completed(), '5000,50');
    await user.click(submit());
    const card = await resultOf('Перевод выполнен');
    expect(text(card)).toContain('5 000,00 ₽');
    expect(text(card)).toContain('maria@example.com');
    expect(text(card)).toContain('Комиссия 50,00 ₽');
    expect(mock.posts()).toHaveLength(1);
    expect(mock.posts()[0]?.body).toBe(
      '{"fromAccountId":"rub-1","toAccountId":"other","amount":5000.50,"currency":"RUB"}',
    );
    expect(mock.keys()[0]).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(queryClient.getQueryState(accountsQueryKey)?.dataUpdateCount).toBeGreaterThan(1);
    });
  });

  it('200 (повтор) показывается так же, нулевая комиссия: «Без комиссии»', async () => {
    const { user } = await setup(() => jsonText(transfer('COMPLETED', ',"fee":0.00'), 200));
    await user.click(submit());
    expect(text(await resultOf('Перевод выполнен'))).toContain('Без комиссии');
  });

  it('FAILED: причина по-русски, форма остаётся заполненной, новый перевод с новым ключом', async () => {
    const { user, mock } = await setup((call) =>
      call === 1
        ? jsonText(transfer('FAILED', ',"failureReason":"INSUFFICIENT_FUNDS"'), 201)
        : completed(),
    );
    await user.click(submit());
    const card = await resultOf('Перевод не выполнен');
    expect(card).toHaveTextContent('На счёте не хватает денег на сумму и комиссию.');
    expect(card).not.toHaveTextContent('INSUFFICIENT_FUNDS');
    await user.click(screen.getByRole('button', { name: 'Изменить и повторить' }));
    expect(screen.getByLabelText('Сумма, ₽')).toHaveValue('5000');
    await user.click(submit());
    await resultOf('Перевод выполнен');
    expect(mock.keys()[1]).not.toBe(mock.keys()[0]);
  });

  it('202: «в обработке», повторной отправки не предлагает', async () => {
    const { user } = await setup(() => jsonText(transfer('PENDING'), 202));
    await user.click(submit());
    const card = await resultOf('Перевод в обработке');
    expect(card).toHaveTextContent('Отправлять перевод повторно не нужно');
    expect(screen.getByRole('link', { name: 'К списку переводов' })).toBeInTheDocument();
  });

  it('«Ещё перевод» очищает получателя и сумму', async () => {
    const { user } = await setup(() => completed());
    await user.click(submit());
    await user.click(await screen.findByRole('button', { name: 'Ещё перевод' }));
    expect(screen.getByLabelText('Почта получателя')).toHaveValue('');
    expect(screen.getByLabelText('Сумма, ₽')).toHaveValue('');
  });

  it('двойное нажатие отправляет один запрос, поля на это время заблокированы', async () => {
    let answer: (response: Response) => void = () => undefined;
    const { mock } = await setup(
      () =>
        new Promise<Response>((resolve) => {
          answer = resolve;
        }),
    );
    const form = submit().closest('form') as HTMLFormElement;
    fireEvent.submit(form);
    fireEvent.submit(form);
    await waitFor(() => {
      expect(screen.getByLabelText('Сумма, ₽')).toBeDisabled();
    });
    fireEvent.submit(form);
    expect(mock.posts()).toHaveLength(1);
    answer(completed());
    await resultOf('Перевод выполнен');
    expect(mock.posts()).toHaveLength(1);
  });

  it('пока получатель не найден, ничего не уходит', async () => {
    const user = userEvent.setup();
    const mock = backend(() => completed());
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await user.type(await screen.findByLabelText('Почта получателя'), 'maria@example.com');
    await user.type(screen.getByLabelText('Сумма, ₽'), '10');
    await user.click(submit());
    expect(screen.getByText('Дождитесь, пока найдётся получатель')).toBeInTheDocument();
    expect(mock.posts()).toHaveLength(0);
  });
});

describe('перевод: ошибки отправки', () => {
  it.each([
    [502, 'UPSTREAM_ERROR'],
    [503, 'RESOURCE_BUSY'],
    [503, 'CONCURRENT_MODIFICATION'],
  ])('%i %s: повтор идёт с тем же ключом', async (status, code) => {
    const { user, mock } = await setup((call) =>
      call === 1 ? apiErrorResponse(status, code) : completed(200),
    );
    await user.click(submit());
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Повторное нажатие безопасно');
    expect(alert).not.toHaveTextContent('сообщение сервера');
    await user.click(submit());
    await resultOf('Перевод выполнен');
    expect(mock.keys()[1]).toBe(mock.keys()[0]);
  });

  it('обрыв связи, а перевод прошёл: повтор не блокируется новым балансом и идёт с тем же ключом', async () => {
    const user = userEvent.setup();
    const mock = backend((call) => {
      if (call === 1) {
        mock.state.balance = '0';
        throw new TypeError('Failed to fetch');
      }
      return completed(200);
    });
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await fill(user);
    await user.click(submit());
    expect(await screen.findByRole('alert')).toHaveTextContent('Нет связи с сервером');
    await waitFor(() => {
      expect(text(screen.getByLabelText('Со счёта'))).toContain('0,00 ₽');
      expect(text(screen.getByLabelText('Со счёта'))).not.toContain('10 000');
    });
    await user.click(submit());
    await resultOf('Перевод выполнен');
    expect(mock.keys()[1]).toBe(mock.keys()[0]);
  });

  it('после ошибки изменили сумму: это новый перевод с новым ключом', async () => {
    const { user, mock } = await setup((call) =>
      call === 1 ? apiErrorResponse(503, 'RESOURCE_BUSY') : completed(),
    );
    await user.click(submit());
    await screen.findByRole('alert');
    const amount = screen.getByLabelText('Сумма, ₽');
    await user.clear(amount);
    await user.type(amount, '100');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    await user.click(submit());
    await resultOf('Перевод выполнен');
    expect(mock.keys()[1]).not.toBe(mock.keys()[0]);
  });

  it('429: время ожидания из Retry-After', async () => {
    const { user } = await setup(() =>
      apiErrorResponse(429, 'RATE_LIMITED', { headers: { 'Retry-After': '30' } }),
    );
    await user.click(submit());
    expect(await screen.findByRole('alert')).toHaveTextContent('Повторите через 30 с.');
  });

  it.each([
    [422, 'SAME_ACCOUNT', 'Нельзя перевести на тот же счёт'],
    [400, 'VALIDATION_FAILED', 'Сервер не принял данные перевода'],
    [409, 'IDEMPOTENCY_KEY_REUSED', 'Нажмите кнопку ещё раз'],
  ])('%i %s: понятный текст', async (status, code, expected) => {
    const { user } = await setup(() => apiErrorResponse(status, code));
    await user.click(submit());
    expect(await screen.findByRole('alert')).toHaveTextContent(expected);
  });
});

describe('перевод: имя на экране результата', () => {
  async function send(response: () => Response) {
    const user = userEvent.setup();
    const mock = backend(response, 'Мария К.');
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await fill(user);
    await user.click(submit());
  }

  it('выполнен: имя из ответа перевода вместе с почтой', async () => {
    await send(() => jsonText(transfer('COMPLETED', ',"fee":0,"recipientName":"Мария С."'), 201));
    expect(await resultOf('Перевод выполнен')).toHaveTextContent('Мария С. · maria@example.com');
  });

  it('в обработке имени в переводе ещё нет: берётся из поиска', async () => {
    await send(() => jsonText(transfer('PENDING', ',"recipientName":null'), 202));
    expect(await resultOf('Перевод в обработке')).toHaveTextContent('Мария К. · maria@example.com');
  });
});

describe('перевод с главной на десктопе', () => {
  function home(width: number) {
    const mock = backend(() => completed());
    renderApp('/', { fetchImpl: mock.fetchImpl, width });
    return mock;
  }

  it('форма рядом с переводами; после отправки без «Готово», «Ещё перевод» очищает поля', async () => {
    const user = userEvent.setup();
    const mock = home(1280);
    const panel = await screen.findByRole('region', { name: 'Новый перевод' });
    expect(screen.getByRole('region', { name: 'Последние переводы' })).toBeInTheDocument();

    await fill(user);
    await user.click(submit());

    expect(panel).toContainElement(
      await screen.findByRole('heading', { name: 'Перевод выполнен' }),
    );
    expect(mock.posts()).toHaveLength(1);
    expect(screen.queryByRole('link', { name: 'Готово' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Ещё перевод' }));
    expect(screen.getByLabelText('Почта получателя')).toHaveValue('');
    expect(screen.getByLabelText('Сумма, ₽')).toHaveValue('');
  });

  it('на телефоне формы на главной нет', async () => {
    home(390);
    await screen.findByRole('region', { name: 'Последние переводы' });
    expect(screen.queryByLabelText('Почта получателя')).not.toBeInTheDocument();
  });
});
