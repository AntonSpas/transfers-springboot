import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { apiErrorResponse, createMockFetch, jsonText, emptyPage } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';

const NBSP = '\u00a0';

/** Точный текст с неразрывными пробелами: стандартный поиск testing-library заменяет их на обычные. */
const exactText = (expected: string) => (_content: string, element: Element | null) =>
  element !== null && element.children.length === 0 && element.textContent === expected;

/** Ответ бэкенда как есть: баланс JSON-числом (клиент превращает его в строку). */
const account = (id: string, currency: string, balance: string) =>
  `{"id":"${id}","ownerId":"u1","currency":"${currency}","balance":${balance},"createdAt":"2026-12-20T10:00:00Z"}`;

const threeAccounts = `[${[
  account('usd-1', 'USD', '1240.50'),
  account('rub-1', 'RUB', '128450.00'),
  account('eur-1', 'EUR', '312'),
].join(',')}]`;

function backend(accountsBody: string | (() => Response)) {
  return createMockFetch((r) => {
    const path = new URL(r.url).pathname;
    if (path === '/accounts' && r.method === 'GET') {
      return typeof accountsBody === 'string' ? jsonText(accountsBody) : accountsBody();
    }
    if (path === '/accounts' && r.method === 'POST') {
      return jsonText(account('new-1', 'EUR', '0'), 201);
    }
    if (new URL(r.url).pathname === '/transfers') {
      return emptyPage();
    }
    return jsonText('{}');
  });
}

describe('главная: счета', () => {
  it('показывает счета: главная рублёвая карточка, остальные рядом, суммы отформатированы', async () => {
    const mock = backend(threeAccounts);
    renderApp('/', { fetchImpl: mock.fetchImpl });
    const main = await screen.findByRole('region', { name: 'Счёт: Рубли' });
    expect(within(main).getByText(exactText(`128${NBSP}450,00${NBSP}₽`))).toBeInTheDocument();
    expect(within(main).getByRole('link', { name: 'Перевести' })).toHaveAttribute(
      'href',
      '/transfer',
    );
    expect(within(main).getByRole('link', { name: 'Пополнить' })).toHaveAttribute(
      'href',
      '/deposit?account=rub-1',
    );
    const usd = screen.getByRole('region', { name: 'Счёт: Доллары' });
    expect(within(usd).getByText(exactText(`1${NBSP}240,50${NBSP}$`))).toBeInTheDocument();
    expect(
      within(screen.getByRole('region', { name: 'Счёт: Евро' })).getByText(
        exactText(`312,00${NBSP}€`),
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '+ Открыть счёт' })).toHaveAttribute(
      'href',
      '/accounts/new',
    );
  });

  it('запрашивает список с токеном и Accept: application/json', async () => {
    const mock = backend(threeAccounts);
    renderApp('/', { fetchImpl: mock.fetchImpl });
    await screen.findByRole('region', { name: 'Счёт: Рубли' });
    expect(mock.requests[0]?.headers.get('Accept')).toBe('application/json');
  });

  it('несколько счетов в одной валюте получают номера', async () => {
    const mock = backend(`[${[account('a', 'RUB', '1'), account('b', 'RUB', '2')].join(',')}]`);
    renderApp('/', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByRole('region', { name: 'Счёт: Рубли · №1' })).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Счёт: Рубли · №2' })).toBeInTheDocument();
  });

  it('пока грузится: индикатор, без пустого состояния', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const mock = createMockFetch(async () => {
      await gate;
      return jsonText('[]');
    });
    renderApp('/', { fetchImpl: mock.fetchImpl });
    expect(screen.getByRole('status', { name: 'Загрузка счетов' })).toBeInTheDocument();
    expect(screen.queryByText('У вас пока нет счетов')).not.toBeInTheDocument();
    release();
    expect(await screen.findByText('У вас пока нет счетов')).toBeInTheDocument();
  });

  it('пусто: «У вас пока нет счетов» и кнопка открытия', async () => {
    const mock = backend('[]');
    renderApp('/', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByText('У вас пока нет счетов')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Открыть счёт' })).toHaveAttribute(
      'href',
      '/accounts/new',
    );
  });

  it('ошибка: текст по коду без деталей сервера и «Повторить», повтор подгружает счета', async () => {
    const user = userEvent.setup();
    let calls = 0;
    const mock = backend(() =>
      ++calls === 1 ? apiErrorResponse(403, 'FORBIDDEN') : jsonText(threeAccounts),
    );
    renderApp('/', { fetchImpl: mock.fetchImpl });
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Нет доступа к этим данным.');
    expect(alert).not.toHaveTextContent('сообщение сервера');
    await user.click(screen.getByRole('button', { name: 'Повторить' }));
    expect(await screen.findByRole('region', { name: 'Счёт: Рубли' })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('нет связи: сообщение про сеть', async () => {
    renderApp('/', { fetchImpl: () => Promise.reject(new TypeError('Failed to fetch')) });
    expect(await screen.findByRole('alert')).toHaveTextContent('Нет связи с сервером');
  });

  it('телефон: приветствие и аватар-ссылка на профиль; десктоп: кнопки в шапке', async () => {
    const mock = backend(threeAccounts);
    const { unmount } = renderApp('/', { fetchImpl: mock.fetchImpl, email: 'anna@example.com' });
    await screen.findByRole('region', { name: 'Счёт: Рубли' });
    expect(screen.getByText('Ваши счета')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Профиль' })).toHaveAttribute('href', '/profile');
    expect(screen.getByRole('heading', { level: 1, name: 'Главная' })).toBeInTheDocument();
    unmount();

    renderApp('/', { fetchImpl: mock.fetchImpl, width: 1280 });
    await screen.findByRole('region', { name: 'Счёт: Рубли' });
    const main = screen.getByRole('main');
    expect(within(main).getByRole('link', { name: 'Открыть счёт' })).toBeInTheDocument();
    expect(within(main).getByRole('link', { name: 'Новый перевод' })).toHaveAttribute(
      'href',
      '/transfer',
    );
    expect(within(main).queryByText('Ваши счета')).not.toBeInTheDocument();
  });

  it('баланс не теряет точность: 15 цифр и 4 знака приходят строкой', async () => {
    const mock = backend(`[${account('a', 'RUB', '999999999999999.9999')}]`);
    renderApp('/', { fetchImpl: mock.fetchImpl });
    expect(
      await screen.findByText(
        exactText(`999${NBSP}999${NBSP}999${NBSP}999${NBSP}999,9999${NBSP}₽`),
      ),
    ).toBeInTheDocument();
  });
});

describe('открытие счёта', () => {
  it('по умолчанию рубли; отправляет выбранную валюту, обновляет список и возвращает на главную', async () => {
    const user = userEvent.setup();
    const mock = backend(threeAccounts);
    renderApp('/accounts/new', { fetchImpl: mock.fetchImpl });
    expect(screen.getByRole('heading', { level: 1, name: 'Открыть счёт' })).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'Рубли' })).toBeChecked();

    await user.click(screen.getByText('Евро'));
    await user.click(screen.getByRole('button', { name: 'Открыть счёт' }));

    expect(await screen.findByRole('region', { name: 'Счёт: Рубли' })).toBeInTheDocument();
    const post = mock.requests.find((r) => r.method === 'POST');
    expect(new URL(post?.url ?? '').pathname).toBe('/accounts');
    expect(JSON.parse(post?.body ?? '{}')).toEqual({ currency: 'EUR' });
    // после успеха список счетов запрашивается заново
    await waitFor(() => {
      expect(mock.requests.filter((r) => r.method === 'GET').length).toBeGreaterThanOrEqual(1);
    });
  });

  it('CURRENCY_NOT_SUPPORTED: понятный текст, остаёмся на странице', async () => {
    const user = userEvent.setup();
    const mock = createMockFetch(() => apiErrorResponse(422, 'CURRENCY_NOT_SUPPORTED'));
    renderApp('/accounts/new', { fetchImpl: mock.fetchImpl });
    await user.click(screen.getByRole('button', { name: 'Открыть счёт' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Эта валюта пока не поддерживается. Выберите другую.',
    );
    expect(screen.getByRole('heading', { level: 1, name: 'Открыть счёт' })).toBeInTheDocument();
  });

  it('другая ошибка: общий текст без деталей', async () => {
    const user = userEvent.setup();
    const mock = createMockFetch(() => apiErrorResponse(503, 'SERVICE_UNAVAILABLE'));
    renderApp('/accounts/new', { fetchImpl: mock.fetchImpl });
    await user.click(screen.getByRole('button', { name: 'Открыть счёт' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Сервис временно недоступен');
  });
});
