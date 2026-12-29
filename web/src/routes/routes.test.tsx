import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { renderApp } from '../test/renderApp';

describe('маршруты', () => {
  it.each([
    ['/', 'Главная'],
    ['/transfer', 'Новый перевод'],
    ['/history', 'История'],
    ['/more', 'Ещё'],
    ['/notifications', 'Уведомления'],
    ['/deposit', 'Пополнение счёта'],
    ['/accounts/new', 'Открыть счёт'],
  ])('%s показывает заголовок «%s»', (path, heading) => {
    renderApp(path);
    expect(screen.getByRole('heading', { level: 1, name: heading })).toBeInTheDocument();
  });

  it('профиль открывается на телефоне и планшете', () => {
    for (const width of [390, 1023]) {
      const { unmount } = renderApp('/profile', { width });
      expect(screen.getByRole('heading', { level: 1, name: 'Профиль' })).toBeInTheDocument();
      unmount();
    }
  });

  it('на десктопе профиля нет: адрес ведёт на главную', () => {
    renderApp('/profile', { width: 1280 });
    expect(screen.getByRole('heading', { level: 1, name: 'Главная' })).toBeInTheDocument();
  });

  it('вход и регистрация открываются без сессии и без меню', () => {
    renderApp('/login', { authenticated: false });
    expect(screen.getByRole('heading', { level: 1, name: 'С возвращением' })).toBeInTheDocument();
    expect(
      screen.queryByRole('navigation', { name: 'Основная навигация' }),
    ).not.toBeInTheDocument();
  });

  it('между входом и регистрацией можно переходить по ссылкам', async () => {
    const user = userEvent.setup();
    renderApp('/login', { authenticated: false });
    await user.click(screen.getByRole('link', { name: 'Создать' }));
    expect(screen.getByRole('heading', { level: 1, name: 'Создать аккаунт' })).toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: 'Войти' }));
    expect(screen.getByRole('heading', { level: 1, name: 'С возвращением' })).toBeInTheDocument();
  });

  it('защищённые страницы без сессии отправляют на вход', () => {
    for (const path of ['/', '/transfer', '/history', '/more', '/notifications', '/profile']) {
      const { unmount } = renderApp(path, { authenticated: false });
      expect(screen.getByRole('heading', { level: 1, name: 'С возвращением' })).toBeInTheDocument();
      unmount();
    }
  });

  it('неизвестный адрес показывает «Страница не найдена»', () => {
    renderApp('/нет-такой');
    expect(
      screen.getByRole('heading', { level: 1, name: 'Страница не найдена' }),
    ).toBeInTheDocument();
  });

  it('заголовок вкладки меняется вместе со страницей', () => {
    renderApp('/history');
    expect(document.title).toBe('История · Transfers');
  });
});

describe('экран «Ещё»', () => {
  it('содержит ссылки из макета', () => {
    renderApp('/more');
    const main = screen.getByRole('main');
    const links = within(main).getAllByRole('link');
    expect(links.map((link) => link.getAttribute('href'))).toEqual([
      '/deposit',
      '/accounts/new',
      '/notifications',
      '/profile',
    ]);
    expect(within(main).getByText('Пополнить счёт')).toBeInTheDocument();
    expect(within(main).getByText('Уведомления')).toBeInTheDocument();
  });
});
