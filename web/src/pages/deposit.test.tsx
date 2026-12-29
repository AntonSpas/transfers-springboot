import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { apiErrorResponse, createMockFetch, jsonText, emptyPage } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';

const NBSP = '\u00a0';
const exactText = (expected: string) => (_content: string, element: Element | null) =>
  element !== null && element.children.length === 0 && element.textContent === expected;

const account = (id: string, currency: string, balance: string) =>
  `{"id":"${id}","ownerId":"u1","currency":"${currency}","balance":${balance},"createdAt":"2026-12-20T10:00:00Z"}`;

const oneAccount = `[${account('rub-1', 'RUB', '128450.00')}]`;
const twoAccounts = `[${account('rub-1', 'RUB', '128450.00')},${account('usd-1', 'USD', '1240.50')}]`;

type Respond = (call: number) => Response;

function backend(accountsBody: string, deposit: Respond) {
  let depositCalls = 0;
  const mock = createMockFetch((r) => {
    const path = new URL(r.url).pathname;
    if (path === '/accounts' && r.method === 'GET') {
      return jsonText(accountsBody);
    }
    if (/\/deposits$/.test(path)) {
      depositCalls += 1;
      return deposit(depositCalls);
    }
    if (new URL(r.url).pathname === '/transfers') {
      return emptyPage();
    }
    return jsonText('{}');
  });
  const deposits = () => mock.requests.filter((r) => r.url.endsWith('/deposits'));
  return { ...mock, deposits };
}

const ok = (amount: string, balanceAfter: string, status = 201) =>
  jsonText(
    `{"id":"t1","accountId":"rub-1","type":"DEPOSIT","amount":${amount},"balanceAfter":${balanceAfter},"createdAt":"2026-12-23T10:00:00Z"}`,
    status,
  );

describe('пополнение: форма', () => {
  it('один счёт: подпись и баланс, поле суммы, кнопка без суммы названа просто «Пополнить»', async () => {
    const mock = backend(oneAccount, () => ok('1', '2'));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByText(exactText(`128${NBSP}450,00${NBSP}₽`))).toBeInTheDocument();
    expect(screen.getByLabelText('Сумма, ₽')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Пополнить' })).toBeInTheDocument();
  });

  it('кнопка показывает сумму: «Пополнить на 20 000,00 ₽» (ввод с запятой и пробелами)', async () => {
    const user = userEvent.setup();
    const mock = backend(oneAccount, () => ok('1', '2'));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    await user.type(await screen.findByLabelText('Сумма, ₽'), '20 000,5');
    expect(
      screen.getByRole('button', { name: `Пополнить на 20${NBSP}000,50${NBSP}₽` }),
    ).toBeInTheDocument();
  });

  it('кнопки +1 000, +5 000, +10 000 прибавляют к сумме без number', async () => {
    const user = userEvent.setup();
    const mock = backend(oneAccount, () => ok('1', '2'));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    const input = await screen.findByLabelText('Сумма, ₽');
    await user.click(screen.getByRole('button', { name: /^\+1\s000$/ }));
    await user.click(screen.getByRole('button', { name: /^\+10\s000$/ }));
    expect(input).toHaveValue(`11${NBSP}000,00`);
    await user.clear(input);
    await user.type(input, '0,5');
    await user.click(screen.getByRole('button', { name: /^\+5\s000$/ }));
    expect(input).toHaveValue(`5${NBSP}000,50`);
  });

  it('несколько счетов: выбор счёта; параметр ?account= выбирает счёт', async () => {
    const mock = backend(twoAccounts, () => ok('1', '2'));
    renderApp('/deposit?account=usd-1', { fetchImpl: mock.fetchImpl });
    const select = await screen.findByLabelText('Счёт');
    expect(select).toHaveValue('usd-1');
    expect(screen.getByLabelText('Сумма, $')).toBeInTheDocument();
  });

  it('неизвестный ?account= игнорируется', async () => {
    const mock = backend(twoAccounts, () => ok('1', '2'));
    renderApp('/deposit?account=нет-такого', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByLabelText('Счёт')).toHaveValue('rub-1');
  });
});

describe('пополнение: проверки до отправки', () => {
  it.each([
    ['', 'Введите сумму'],
    ['abc', 'Введите сумму цифрами'],
    ['0', 'Сумма должна быть больше нуля'],
    ['-5', 'Введите сумму цифрами'],
    ['10,555', 'Не больше двух знаков после запятой'],
    ['1234567890123456', 'Введите сумму цифрами'],
  ])('«%s»: «%s», запрос не уходит', async (input, message) => {
    const user = userEvent.setup();
    const mock = backend(oneAccount, () => ok('1', '2'));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    const field = await screen.findByLabelText('Сумма, ₽');
    if (input) {
      await user.type(field, input);
    }
    await user.click(screen.getByRole('button', { name: /^Пополнить/ }));
    expect(await screen.findByText(new RegExp(message))).toBeInTheDocument();
    expect(mock.deposits()).toHaveLength(0);
  });
});

describe('пополнение: отправка', () => {
  it('201: отправляет сумму числом, ключ в заголовке, показывает итог, обновляет счета', async () => {
    const user = userEvent.setup();
    const mock = backend(oneAccount, () => ok('20000.50', '148450.50'));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    await user.type(await screen.findByLabelText('Сумма, ₽'), '20000,5');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));

    const status = await screen.findByRole('status');
    expect(
      within(status).getByText(exactText(`Счёт пополнен на 20${NBSP}000,50${NBSP}₽`)),
    ).toBeInTheDocument();
    expect(within(status).getByText(/148\s450,50/)).toBeInTheDocument();

    const [call] = mock.deposits();
    expect(new URL(call?.url ?? '').pathname).toBe('/accounts/rub-1/deposits');
    expect(call?.body).toBe('{"amount":20000.5}');
    expect(call?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);

    // список счетов запрошен повторно после успеха
    expect(
      mock.requests.filter((r) => r.method === 'GET' && r.url.endsWith('/accounts')).length,
    ).toBeGreaterThanOrEqual(2);
  });

  it('после пополнения история этого счёта помечается устаревшей', async () => {
    const user = userEvent.setup();
    const mock = backend(oneAccount, () => ok('100', '200'));
    const { queryClient } = renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    queryClient.setQueryData(['transactions', 'rub-1'], { pages: [], pageParams: [] });
    await user.type(await screen.findByLabelText('Сумма, ₽'), '100');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));
    await screen.findByText(/Счёт пополнен на/);
    expect(queryClient.getQueryState(['transactions', 'rub-1'])?.isInvalidated).toBe(true);
  });

  it('200 (повтор того же ключа) выглядит так же, как 201', async () => {
    const user = userEvent.setup();
    const mock = backend(oneAccount, () => ok('100', '100', 200));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    await user.type(await screen.findByLabelText('Сумма, ₽'), '100');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));
    expect(await screen.findByText(/Счёт пополнен на/)).toBeInTheDocument();
  });

  it('«Пополнить ещё» возвращает пустую форму, следующая операция получает новый ключ', async () => {
    const user = userEvent.setup();
    const mock = backend(oneAccount, () => ok('100', '200'));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    await user.type(await screen.findByLabelText('Сумма, ₽'), '100');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));
    await user.click(await screen.findByRole('button', { name: 'Пополнить ещё' }));
    const field = await screen.findByLabelText('Сумма, ₽');
    expect(field).toHaveValue('');
    await user.type(field, '100');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));
    await screen.findByText(/Счёт пополнен на/);
    const keys = mock.deposits().map((r) => r.headers.get('Idempotency-Key'));
    expect(keys).toHaveLength(2);
    expect(keys[0]).not.toBe(keys[1]);
  });

  it('«Готово» ведёт на главную', async () => {
    const user = userEvent.setup();
    const mock = backend(oneAccount, () => ok('100', '200'));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    await user.type(await screen.findByLabelText('Сумма, ₽'), '100');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));
    await user.click(await screen.findByRole('button', { name: 'Готово' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Главная' })).toBeInTheDocument();
  });

  it('сбой 503: тот же ключ при повторе с теми же данными, другой ключ при другой сумме', async () => {
    const user = userEvent.setup();
    const mock = backend(oneAccount, (call) =>
      call <= 2 ? apiErrorResponse(503, 'RESOURCE_BUSY') : ok('100', '200'),
    );
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    const field = await screen.findByLabelText('Сумма, ₽');
    await user.type(field, '100');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Повторное нажатие безопасно');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));
    await screen.findByRole('alert');
    // меняем сумму: это уже другое пополнение
    await user.clear(field);
    await user.type(field, '200');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));
    await screen.findByText(/Счёт пополнен на/);

    const keys = mock.deposits().map((r) => r.headers.get('Idempotency-Key'));
    expect(keys).toHaveLength(3);
    expect(keys[0]).toBe(keys[1]);
    expect(keys[2]).not.toBe(keys[0]);
  });

  it('нет связи: понятное сообщение, форма остаётся', async () => {
    const user = userEvent.setup();
    let calls = 0;
    const base = backend(oneAccount, () => ok('1', '2'));
    renderApp('/deposit', {
      fetchImpl: (input, init) => {
        const url =
          typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
        if (url.endsWith('/deposits')) {
          calls += 1;
          return Promise.reject(new TypeError('Failed to fetch'));
        }
        return base.fetchImpl(input, init);
      },
    });
    await user.type(await screen.findByLabelText('Сумма, ₽'), '100');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Нет связи с сервером');
    expect(calls).toBe(1);
    expect(screen.getByLabelText('Сумма, ₽')).toHaveValue('100');
  });

  it.each([
    ['INVALID_AMOUNT_PRECISION', 422, 'Не больше двух знаков после запятой'],
    ['VALIDATION_FAILED', 400, 'Введите сумму больше нуля'],
  ])('%s: ошибка под полем суммы', async (code, status, text) => {
    const user = userEvent.setup();
    const mock = backend(oneAccount, () => apiErrorResponse(status, code));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    await user.type(await screen.findByLabelText('Сумма, ₽'), '100');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));
    expect(await screen.findByText(new RegExp(text))).toBeInTheDocument();
    expect(screen.queryByText('сообщение сервера')).not.toBeInTheDocument();
  });

  it.each([
    ['FORBIDDEN', 403],
    ['ACCOUNT_NOT_FOUND', 404],
  ])('%s: «Этот счёт недоступен»', async (code, status) => {
    const user = userEvent.setup();
    const mock = backend(oneAccount, () => apiErrorResponse(status, code));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    await user.type(await screen.findByLabelText('Сумма, ₽'), '100');
    await user.click(screen.getByRole('button', { name: /^Пополнить на/ }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Этот счёт недоступен');
  });

  it('двойной щелчок по кнопке отправляет один запрос', async () => {
    const user = userEvent.setup();
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const base = backend(oneAccount, () => ok('100', '200'));
    renderApp('/deposit', {
      fetchImpl: async (input, init) => {
        const url =
          typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
        if (url.endsWith('/deposits')) {
          await gate;
        }
        return base.fetchImpl(input, init);
      },
    });
    await user.type(await screen.findByLabelText('Сумма, ₽'), '100');
    const button = screen.getByRole('button', { name: /^Пополнить на/ });
    await user.dblClick(button);
    release();
    await screen.findByText(/Счёт пополнен на/);
    expect(base.deposits()).toHaveLength(1);
  });
});

describe('пополнение: состояния страницы', () => {
  it('нет счетов: предлагает открыть', async () => {
    const mock = backend('[]', () => ok('1', '2'));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByText(/У вас пока нет счетов/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Открыть счёт' })).toHaveAttribute(
      'href',
      '/accounts/new',
    );
  });

  it('ошибка загрузки счетов: текст и «Повторить»', async () => {
    const mock = createMockFetch(() => apiErrorResponse(403, 'FORBIDDEN'));
    renderApp('/deposit', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByRole('alert')).toHaveTextContent('Нет доступа');
    expect(screen.getByRole('button', { name: 'Повторить' })).toBeInTheDocument();
  });
});
