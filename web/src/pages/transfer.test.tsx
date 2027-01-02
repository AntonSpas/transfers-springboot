import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { apiErrorResponse, createMockFetch, jsonText, emptyPage } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';

const account = (id: string, currency: string, balance: string) =>
  `{"id":"${id}","ownerId":"u1","currency":"${currency}","balance":${balance},"createdAt":"2026-12-20T10:00:00Z"}`;

const twoAccounts = `[${account('rub-1', 'RUB', '1000')},${account('usd-1', 'USD', '50')}]`;
const found = (id = 'other', currency = 'RUB') =>
  jsonText(`{"accountId":"${id}","currency":"${currency}"}`);

/** Дольше паузы перед поиском (600 мс). */
const wait = { timeout: 3000 };

function backend(lookup: (email: string, currency: string, call: number) => Response) {
  let calls = 0;
  const mock = createMockFetch((r) => {
    const url = new URL(r.url);
    if (url.pathname === '/accounts') {
      return jsonText(twoAccounts);
    }
    if (url.pathname === '/accounts/lookup') {
      calls += 1;
      return lookup(
        url.searchParams.get('email') ?? '',
        url.searchParams.get('currency') ?? '',
        calls,
      );
    }
    if (new URL(r.url).pathname === '/transfers') {
      return emptyPage();
    }
    return jsonText('{}');
  });
  const lookups = () =>
    mock.requests
      .map((r) => new URL(r.url))
      .filter((u) => u.pathname === '/accounts/lookup')
      .map((u) => `${u.searchParams.get('email') ?? ''} ${u.searchParams.get('currency') ?? ''}`);
  return { ...mock, lookups };
}

const status = () => screen.getByRole('status', { name: 'Поиск получателя' });
const emailField = () => screen.findByLabelText('Почта получателя');
const pause = (ms: number) => act(() => new Promise((resolve) => setTimeout(resolve, ms)));

describe('перевод: поиск получателя', () => {
  it('ищет после паузы, один раз, в валюте счёта списания: «Счёт найден · рубли»', async () => {
    const user = userEvent.setup();
    const mock = backend(() => found());
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await user.type(await emailField(), '  Anna@Example.com ');
    await waitFor(() => {
      expect(status()).toHaveTextContent('Счёт найден · рубли');
    }, wait);
    expect(mock.lookups()).toEqual(['anna@example.com RUB']);
  });

  it('неполный адрес не ищется', async () => {
    const user = userEvent.setup();
    const mock = backend(() => found());
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await user.type(await emailField(), 'anna@example');
    await pause(900);
    expect(mock.lookups()).toEqual([]);
    expect(status()).toBeEmptyDOMElement();
  });

  it('не найден: единое сообщение без деталей сервера', async () => {
    const user = userEvent.setup();
    const mock = backend(() => apiErrorResponse(404, 'RECIPIENT_NOT_FOUND'));
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await user.type(await emailField(), 'nobody@example.com');
    await waitFor(() => {
      expect(status()).toHaveTextContent('Получатель не найден. Проверьте почту и валюту счёта.');
    }, wait);
    expect(status()).not.toHaveTextContent('сообщение сервера');
    expect(mock.lookups()).toHaveLength(1);
  });

  it('смена счёта списания ищет в другой валюте; возврат к прежнему не тратит запрос', async () => {
    const user = userEvent.setup();
    const mock = backend((_email, currency) => found(`to-${currency}`, currency));
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await user.type(await emailField(), 'anna@example.com');
    await waitFor(() => {
      expect(status()).toHaveTextContent('рубли');
    }, wait);
    await user.selectOptions(screen.getByLabelText('Со счёта'), 'usd-1');
    await waitFor(() => {
      expect(status()).toHaveTextContent('доллары');
    }, wait);
    expect(screen.getByLabelText('Сумма, $')).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Со счёта'), 'rub-1');
    expect(status()).toHaveTextContent('рубли');
    expect(mock.lookups()).toEqual(['anna@example.com RUB', 'anna@example.com USD']);
  });

  it('своя почта вернула счёт списания: предупреждение', async () => {
    const user = userEvent.setup();
    const mock = backend(() => found('rub-1'));
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await user.type(await emailField(), 'me@example.com');
    await waitFor(() => {
      expect(status()).toHaveTextContent('Это ваш счёт списания');
    }, wait);
  });

  it('429: запросы и кнопка заблокированы до Retry-After, затем поиск повторяется сам', async () => {
    const user = userEvent.setup();
    const mock = backend((_email, _currency, call) =>
      call === 1
        ? apiErrorResponse(429, 'RATE_LIMITED', { headers: { 'Retry-After': '2' } })
        : found(),
    );
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    const field = await emailField();
    await user.type(field, 'anna@example.com');
    await waitFor(() => {
      expect(status()).toHaveTextContent('Слишком много поисков. Повторите через');
    }, wait);
    expect(screen.getByRole('button', { name: 'Отправить' })).toBeDisabled();
    // новый адрес во время блокировки не уходит на сервер
    await user.type(field, 'm');
    await pause(900);
    expect(mock.lookups()).toHaveLength(1);
    await waitFor(
      () => {
        expect(status()).toHaveTextContent('Счёт найден');
      },
      { timeout: 4000 },
    );
    expect(mock.lookups()).toEqual(['anna@example.com RUB', 'anna@example.comm RUB']);
    expect(screen.getByRole('button', { name: 'Отправить' })).toBeEnabled();
  }, 15_000);

  it('ошибка сервера: текст и «Повторить»', async () => {
    const user = userEvent.setup();
    const mock = backend((_email, _currency, call) =>
      call === 1 ? apiErrorResponse(503, 'SERVICE_UNAVAILABLE') : found(),
    );
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await user.type(await emailField(), 'anna@example.com');
    await waitFor(() => {
      expect(status()).toHaveTextContent('Сервис временно недоступен');
    }, wait);
    await user.click(screen.getByRole('button', { name: 'Повторить' }));
    await waitFor(() => {
      expect(status()).toHaveTextContent('Счёт найден');
    }, wait);
  });
});

describe('перевод: форма', () => {
  it('кнопка показывает сумму, комиссия не выдумывается', async () => {
    const user = userEvent.setup();
    const mock = backend(() => found());
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await user.type(await screen.findByLabelText('Сумма, ₽'), '500,5');
    expect(screen.getByRole('button', { name: /^Отправить 500,50/ })).toBeInTheDocument();
    // Ответ сервера без сумм: клиент не подставляет комиссию сам.
    await waitFor(() => {
      expect(screen.getByRole('status', { name: 'Расчёт комиссии' })).toHaveTextContent(
        'Не удалось рассчитать комиссию',
      );
    }, wait);
  });

  it('счёт из ?from=', async () => {
    const mock = backend(() => found());
    renderApp('/transfer?from=usd-1', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByLabelText('Со счёта')).toHaveValue('usd-1');
  });

  it('пустая форма: ошибки под полями', async () => {
    const user = userEvent.setup();
    const mock = backend(() => found());
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await user.click(await screen.findByRole('button', { name: 'Отправить' }));
    expect(screen.getByText('Введите почту')).toBeInTheDocument();
    expect(screen.getByText('Введите сумму')).toBeInTheDocument();
  });

  it('сумма больше баланса: «недостаточно денег»; равная балансу проходит', async () => {
    const user = userEvent.setup();
    const mock = backend(() => found());
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    const amount = await screen.findByLabelText('Сумма, ₽');
    await user.type(amount, '1000,01');
    await user.click(screen.getByRole('button', { name: /^Отправить/ }));
    expect(screen.getByText('На счёте недостаточно денег')).toBeInTheDocument();
    await user.clear(amount);
    await user.type(amount, '1000');
    await user.click(screen.getByRole('button', { name: /^Отправить/ }));
    expect(screen.queryByText('На счёте недостаточно денег')).not.toBeInTheDocument();
  });
});

describe('перевод: имя получателя', () => {
  it('найденный получатель показывается по имени, которое вернул поиск', async () => {
    const user = userEvent.setup();
    const mock = backend(() =>
      jsonText('{"accountId":"other","currency":"RUB","recipientName":"Анна П."}'),
    );
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await user.type(await emailField(), 'anna@example.com');
    await waitFor(() => {
      expect(status()).toHaveTextContent('Счёт найден · Анна П. · рубли');
    }, wait);
  });

  it('имени нет (null): только «Счёт найден» и валюта', async () => {
    const user = userEvent.setup();
    const mock = backend(() =>
      jsonText('{"accountId":"other","currency":"RUB","recipientName":null}'),
    );
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    await user.type(await emailField(), 'anna@example.com');
    await waitFor(() => {
      expect(status()).toHaveTextContent('Счёт найден · рубли');
    }, wait);
    expect(status()).not.toHaveTextContent('null');
  });
});

describe('перевод: комиссия до отправки', () => {
  function feeBackend(preview: (amount: string) => Response) {
    const mock = createMockFetch((r) => {
      const url = new URL(r.url);
      if (url.pathname === '/accounts') {
        return jsonText(twoAccounts);
      }
      if (url.pathname.endsWith('/transfer-fee')) {
        return preview(url.searchParams.get('amount') ?? '');
      }
      if (url.pathname === '/accounts/lookup') {
        return found();
      }
      if (r.method === 'POST') {
        return jsonText(
          '{"id":"t1","fromAccountId":"rub-1","toAccountId":"other","amount":10,"currency":"RUB","status":"PENDING","createdAt":"2026-12-25T10:00:00Z","updatedAt":"2026-12-25T10:00:00Z"}',
          202,
        );
      }
      return emptyPage();
    });
    const asked = () =>
      mock.requests
        .map((r) => new URL(r.url))
        .filter((u) => u.pathname.endsWith('/transfer-fee'))
        .map((u) => `${u.pathname} ${u.searchParams.get('amount') ?? ''}`);
    const posts = () => mock.requests.filter((r) => r.method === 'POST');
    return { ...mock, asked, posts };
  }

  const answer = (fee: string, total: string) =>
    jsonText(`{"amount":1,"currency":"RUB","fee":${fee},"total":${total}}`);
  const line = () => screen.getByRole('status', { name: 'Расчёт комиссии' });
  const lineText = () => line().textContent.replace(/\s/g, ' ');

  async function open(preview: (amount: string) => Response) {
    const user = userEvent.setup();
    const mock = feeBackend(preview);
    renderApp('/transfer', { fetchImpl: mock.fetchImpl });
    const amount = await screen.findByLabelText('Сумма, ₽');
    return { user, mock, amount };
  }

  it('после паузы один запрос по своему счёту: «Комиссия» и «Спишется»', async () => {
    const { user, mock, amount } = await open(() => answer('1.0000', '101.5000'));
    expect(line()).toBeEmptyDOMElement();
    await user.type(amount, '100,50');
    await waitFor(() => {
      expect(lineText()).toContain('Комиссия 1,00 ₽');
    }, wait);
    expect(lineText()).toContain('Спишется 101,50 ₽');
    expect(mock.asked()).toEqual(['/accounts/rub-1/transfer-fee 100.50']);
  });

  it('нулевая комиссия: «Без комиссии»; после правки суммы старые цифры не остаются', async () => {
    const { user, amount } = await open((value) => answer('0.0000', value));
    await user.type(amount, '100');
    await waitFor(() => {
      expect(lineText()).toContain('Без комиссии');
    }, wait);
    await user.type(amount, '0');
    expect(lineText()).toBe('Считаем комиссию…');
    await waitFor(() => {
      expect(lineText()).toContain('Спишется 1 000,00 ₽');
    }, wait);
  });

  it('с комиссией денег не хватает: перевод не уходит', async () => {
    const { user, mock, amount } = await open(() => answer('10.0000', '1010.0000'));
    await user.type(await emailField(), 'anna@example.com');
    await user.type(amount, '1000');
    await waitFor(() => {
      expect(lineText()).toContain('Спишется 1 010,00 ₽');
    }, wait);
    await waitFor(() => {
      expect(status()).toHaveTextContent('Счёт найден');
    }, wait);
    await user.click(screen.getByRole('button', { name: /^Отправить/ }));
    expect(screen.getByText('На счёте не хватает денег на сумму и комиссию')).toBeInTheDocument();
    expect(mock.posts()).toHaveLength(0);
  });

  it('расчёт не удался: об этом сказано, отправить всё равно можно', async () => {
    const { user, mock, amount } = await open(() => apiErrorResponse(503, 'SERVICE_UNAVAILABLE'));
    await user.type(await emailField(), 'anna@example.com');
    await user.type(amount, '10');
    await waitFor(() => {
      expect(lineText()).toContain('Не удалось рассчитать комиссию');
    }, wait);
    await waitFor(() => {
      expect(status()).toHaveTextContent('Счёт найден');
    }, wait);
    await user.click(screen.getByRole('button', { name: /^Отправить/ }));
    await waitFor(() => {
      expect(mock.posts()).toHaveLength(1);
    });
  });
});
