import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { session } from '../api/instance';
import { apiErrorResponse, createMockFetch, jsonText } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';

const EMAIL = 'anna@example.com';
const PASSWORD = 'correct-horse-battery';
const authBody = JSON.stringify({
  userId: 'u1',
  accessToken: 'tok-from-server',
  tokenType: 'Bearer',
  expiresIn: 900,
});

const profile = (firstName: string | null = 'Анна', lastName: string | null = 'Петрова') =>
  jsonText(JSON.stringify({ userId: 'u1', email: EMAIL, firstName, lastName }));

async function fillNames(
  user: ReturnType<typeof userEvent.setup>,
  firstName: string,
  lastName: string,
) {
  if (firstName) {
    await user.type(screen.getByLabelText('Имя'), firstName);
  }
  if (lastName) {
    await user.type(screen.getByLabelText('Фамилия'), lastName);
  }
}

function backend(overrides: Record<string, () => Response> = {}) {
  return createMockFetch((r) => {
    const key = `${r.method} ${new URL(r.url).pathname}`;
    const custom = overrides[key];
    if (custom) {
      return custom();
    }
    if (key === 'POST /auth/logout') {
      return new Response(null, { status: 204 });
    }
    if (key === 'GET /auth/me') {
      return profile();
    }
    return jsonText('[]');
  });
}

async function fill(user: ReturnType<typeof userEvent.setup>, email: string, password: string) {
  if (email) {
    await user.type(screen.getByLabelText('Почта'), email);
  }
  if (password) {
    await user.type(screen.getByLabelText('Пароль'), password);
  }
}

describe('вход', () => {
  it('успешный вход: уходит POST /auth/login с почтой и паролем, человек попадает на главную', async () => {
    const user = userEvent.setup();
    const mock = backend({ 'POST /auth/login': () => jsonText(authBody) });
    renderApp('/login', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fill(user, `  ${EMAIL} `, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Войти' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Главная' })).toBeInTheDocument();
    const login = mock.requests.find((r) => r.url.endsWith('/auth/login'));
    expect(JSON.parse(login?.body ?? '{}')).toEqual({ email: EMAIL, password: PASSWORD });
    expect(login?.headers.get('Accept')).toBe('application/json');
    expect(login?.headers.has('Authorization')).toBe(false);
  });

  it('после входа возвращает на страницу, с которой отправили на вход', async () => {
    const user = userEvent.setup();
    const mock = backend({ 'POST /auth/login': () => jsonText(authBody) });
    renderApp('/history', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Войти' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'История' })).toBeInTheDocument();
  });

  it('пустые поля: ошибки под полями, запрос не уходит', async () => {
    const user = userEvent.setup();
    const mock = backend();
    renderApp('/login', { authenticated: false, fetchImpl: mock.fetchImpl });
    await user.click(screen.getByRole('button', { name: 'Войти' }));
    expect(screen.getByText('Введите почту')).toBeInTheDocument();
    expect(screen.getByText('Введите пароль')).toBeInTheDocument();
    expect(mock.requests).toHaveLength(0);
  });

  it('неверная почта по формату: запрос не уходит', async () => {
    const user = userEvent.setup();
    const mock = backend();
    renderApp('/login', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fill(user, 'anna', PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Войти' }));
    expect(screen.getByText('Проверьте адрес почты')).toBeInTheDocument();
    expect(mock.requests).toHaveLength(0);
  });

  it('INVALID_CREDENTIALS: общая плашка, без подсказки, что именно неверно; поля остаются', async () => {
    const user = userEvent.setup();
    const mock = backend({
      'POST /auth/login': () => apiErrorResponse(401, 'INVALID_CREDENTIALS'),
    });
    renderApp('/login', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Войти' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Неверная почта или пароль.');
    expect(screen.queryByText(/сообщение сервера/)).not.toBeInTheDocument();
    expect(screen.getByLabelText('Почта')).toHaveValue(EMAIL);
    expect(screen.getByRole('heading', { level: 1, name: 'С возвращением' })).toBeInTheDocument();
  });

  it('429: «повторите через N минут» по Retry-After', async () => {
    const user = userEvent.setup();
    const mock = backend({
      'POST /auth/login': () =>
        apiErrorResponse(429, 'RATE_LIMITED', { headers: { 'Retry-After': '840' } }),
    });
    renderApp('/login', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Войти' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Слишком много попыток входа. Повторите через 14 минут.',
    );
  });

  it('нет связи: плашка про сеть', async () => {
    const user = userEvent.setup();
    renderApp('/login', {
      authenticated: false,
      fetchImpl: () => Promise.reject(new TypeError('Failed to fetch')),
    });
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Войти' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Нет связи с сервером');
  });

  it('пароль не попадает ни в хранилище браузера, ни в console', async () => {
    const user = userEvent.setup();
    const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((m) =>
      vi.spyOn(console, m).mockImplementation(() => undefined),
    );
    const mock = backend({ 'POST /auth/login': () => jsonText(authBody) });
    renderApp('/login', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Войти' }));
    await screen.findByRole('heading', { level: 1, name: 'Главная' });
    const entries = (storage: Storage) => Object.keys(storage).map((k) => [k, storage.getItem(k)]);
    const dump = JSON.stringify([entries(localStorage), entries(sessionStorage), document.cookie]);
    expect(dump).not.toContain(PASSWORD);
    expect(dump).not.toContain('tok-from-server');
    for (const spy of spies) {
      expect(JSON.stringify(spy.mock.calls)).not.toContain(PASSWORD);
      expect(JSON.stringify(spy.mock.calls)).not.toContain('tok-from-server');
      spy.mockRestore();
    }
  });

  it('вошедшего экран входа не показывает: отправляет на главную', () => {
    renderApp('/login');
    expect(screen.getByRole('heading', { level: 1, name: 'Главная' })).toBeInTheDocument();
  });
});

describe('регистрация', () => {
  it('успех: POST /auth/register с приведённым именем, человек сразу внутри', async () => {
    const user = userEvent.setup();
    const mock = backend({ 'POST /auth/register': () => jsonText(authBody, 201) });
    renderApp('/register', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fillNames(user, '  Jean-Luc ', 'O’Neil');
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Создать аккаунт' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Главная' })).toBeInTheDocument();
    const call = mock.requests.find((r) => r.url.endsWith('/auth/register'));
    expect(JSON.parse(call?.body ?? '{}')).toEqual({
      email: EMAIL,
      password: PASSWORD,
      firstName: 'Jean-Luc',
      lastName: "O'Neil",
    });
  });

  it('пустые имя и фамилия: ошибки под полями, запрос не уходит', async () => {
    const user = userEvent.setup();
    const mock = backend();
    renderApp('/register', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Создать аккаунт' }));
    expect(screen.getByText('Введите имя')).toBeInTheDocument();
    expect(screen.getByText('Введите фамилию')).toBeInTheDocument();
    expect(mock.requests).toHaveLength(0);
  });

  it.each([
    ['A', 'Petrova', 'От 2 до 50 символов'],
    ['Anna1', 'Petrova', /Только русские или только латинские/],
    ['Анна', 'Petrova', 'Имя и фамилия должны быть на одном языке'],
  ])('имя «%s %s» не проходит', async (firstName, lastName, message) => {
    const user = userEvent.setup();
    const mock = backend();
    renderApp('/register', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fillNames(user, firstName, lastName);
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Создать аккаунт' }));
    expect(screen.getByText(message)).toBeInTheDocument();
    expect(mock.requests).toHaveLength(0);
  });

  it('INVALID_NAME от сервера: сообщение под фамилией', async () => {
    const user = userEvent.setup();
    const mock = backend({
      'POST /auth/register': () => apiErrorResponse(400, 'INVALID_NAME'),
    });
    renderApp('/register', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fillNames(user, 'Анна', 'Петрова');
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Создать аккаунт' }));
    expect(await screen.findByText('Имя и фамилия должны быть на одном языке')).toBeInTheDocument();
    expect(screen.getByLabelText('Фамилия')).toBeInvalid();
  });

  it('короткий пароль: ошибка под полем, запрос не уходит', async () => {
    const user = userEvent.setup();
    const mock = backend();
    renderApp('/register', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fillNames(user, 'Анна', 'Петрова');
    await fill(user, EMAIL, '1234567');
    await user.click(screen.getByRole('button', { name: 'Создать аккаунт' }));
    expect(screen.getByText('Не короче 8 символов')).toBeInTheDocument();
    expect(mock.requests).toHaveLength(0);
  });

  it('EMAIL_ALREADY_REGISTERED: сообщение под полем почты', async () => {
    const user = userEvent.setup();
    const mock = backend({
      'POST /auth/register': () => apiErrorResponse(409, 'EMAIL_ALREADY_REGISTERED'),
    });
    renderApp('/register', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fillNames(user, 'Анна', 'Петрова');
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Создать аккаунт' }));
    expect(
      await screen.findByText('Эта почта уже зарегистрирована. Войдите или укажите другую.'),
    ).toBeInTheDocument();
    expect(screen.getByLabelText('Почта')).toBeInvalid();
  });

  it('INVALID_PASSWORD: сообщение под полем пароля', async () => {
    const user = userEvent.setup();
    const mock = backend({
      'POST /auth/register': () => apiErrorResponse(400, 'INVALID_PASSWORD'),
    });
    renderApp('/register', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fillNames(user, 'Анна', 'Петрова');
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Создать аккаунт' }));
    expect(await screen.findByText(/Пароль не подходит/)).toBeInTheDocument();
  });

  it('VALIDATION_FAILED с нарушением по полю email: ошибка под почтой', async () => {
    const user = userEvent.setup();
    const mock = backend({
      'POST /auth/register': () =>
        apiErrorResponse(400, 'VALIDATION_FAILED', {
          violations: [{ field: 'email', message: 'технический текст' }],
        }),
    });
    renderApp('/register', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fillNames(user, 'Анна', 'Петрова');
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Создать аккаунт' }));
    expect(await screen.findByText('Проверьте адрес почты')).toBeInTheDocument();
    expect(screen.queryByText('технический текст')).not.toBeInTheDocument();
  });

  it('429: плашка с ожиданием', async () => {
    const user = userEvent.setup();
    const mock = backend({
      'POST /auth/register': () =>
        apiErrorResponse(429, 'RATE_LIMITED', { headers: { 'Retry-After': '30' } }),
    });
    renderApp('/register', { authenticated: false, fetchImpl: mock.fetchImpl });
    await fillNames(user, 'Анна', 'Петрова');
    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Создать аккаунт' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Слишком много попыток регистрации. Повторите через 30 секунд.',
    );
  });
});

describe('выход и защита маршрутов', () => {
  it('«Выйти» в профиле: POST /auth/logout, экран входа, кэш пуст; после нового входа не возвращает на профиль', async () => {
    const user = userEvent.setup();
    const mock = backend({ 'POST /auth/login': () => jsonText(authBody) });
    const { queryClient } = renderApp('/profile', { fetchImpl: mock.fetchImpl });
    await screen.findByText(EMAIL);
    expect(queryClient.getQueryData(['accounts'])).toBeDefined();

    await user.click(screen.getByRole('button', { name: 'Выйти' }));
    expect(
      await screen.findByRole('heading', { level: 1, name: 'С возвращением' }),
    ).toBeInTheDocument();
    expect(mock.requests.some((r) => r.url.endsWith('/auth/logout'))).toBe(true);
    expect(queryClient.getQueryData(['accounts'])).toBeUndefined();

    await fill(user, EMAIL, PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Войти' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Главная' })).toBeInTheDocument();
  });

  it('сессия истекла (refresh отклонён): экран входа, после входа возврат на ту же страницу', async () => {
    const user = userEvent.setup();
    let accountCalls = 0;
    const mock = backend({
      // Первый запрос получает 401 (токен «просрочен»); после нового входа запросы проходят.
      'GET /accounts': () =>
        ++accountCalls === 1 ? apiErrorResponse(401, 'UNAUTHORIZED') : jsonText('[]'),
      'POST /auth/refresh': () => apiErrorResponse(401, 'INVALID_REFRESH_TOKEN'),
      'POST /auth/login': () => jsonText(authBody),
    });
    // Здесь нужна настоящая связка api → сессия (одиночка из src/api/instance), как в приложении.
    session.signIn('old-token');
    try {
      renderApp('/profile', { service: session, fetchImpl: mock.fetchImpl });
      expect(
        await screen.findByRole('heading', { level: 1, name: 'С возвращением' }),
      ).toBeInTheDocument();
      expect(mock.requests.filter((r) => r.url.endsWith('/auth/refresh'))).toHaveLength(1);
      await fill(user, EMAIL, PASSWORD);
      await user.click(screen.getByRole('button', { name: 'Войти' }));
      expect(await screen.findByRole('heading', { level: 1, name: 'Профиль' })).toBeInTheDocument();
    } finally {
      await session.signOut();
    }
  });
});

describe('профиль', () => {
  it('показывает имя, почту, число счетов, тему и выход', async () => {
    const mock = backend({
      'GET /accounts': () =>
        jsonText(
          JSON.stringify(
            ['a', 'b', 'c'].map((id) => ({
              id,
              ownerId: 'u1',
              currency: 'RUB',
              balance: 1,
              createdAt: '2026-12-20T10:00:00Z',
            })),
          ),
        ),
    });
    renderApp('/profile', { fetchImpl: mock.fetchImpl });
    expect(screen.getByRole('heading', { level: 1, name: 'Профиль' })).toBeInTheDocument();
    expect(await screen.findByText('Анна Петрова')).toBeInTheDocument();
    expect(screen.getByText(EMAIL)).toBeInTheDocument();
    expect(await screen.findByText('3 счёта')).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'Тёмная' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Выйти' })).toBeInTheDocument();
    expect(screen.getByText(/потребуется войти снова/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Назад' })).toHaveAttribute('href', '/more');
  });

  it('пользователь без имени (заведён раньше): показывает почту', async () => {
    const mock = backend({ 'GET /auth/me': () => profile(null, null) });
    renderApp('/profile', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByText(EMAIL)).toBeInTheDocument();
    expect(screen.queryByText('Анна Петрова')).not.toBeInTheDocument();
  });

  it('профиль не загрузился: «Пользователь», экран работает', async () => {
    const mock = backend({ 'GET /auth/me': () => apiErrorResponse(500, 'INTERNAL_ERROR') });
    renderApp('/profile', { fetchImpl: mock.fetchImpl });
    expect(screen.getByText('Пользователь')).toBeInTheDocument();
    await waitFor(() => {
      expect(screen.getByText('0 счетов')).toBeInTheDocument();
    });
    expect(screen.getByRole('button', { name: 'Выйти' })).toBeInTheDocument();
  });

  it('карточка в боковом меню показывает имя и почту', async () => {
    const mock = backend();
    renderApp('/', { width: 1280, fetchImpl: mock.fetchImpl });
    const side = screen.getByRole('complementary');
    expect(await within(side).findByText('Анна Петрова')).toBeInTheDocument();
    expect(within(side).getByText(EMAIL)).toBeInTheDocument();
  });

  it('главная на телефоне здоровается по имени', async () => {
    const mock = backend();
    renderApp('/', { fetchImpl: mock.fetchImpl });
    expect(await screen.findByText(/, Анна$/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Профиль' })).toHaveTextContent('А');
  });
});
