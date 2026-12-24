import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { renderApp } from '../test/renderApp';

const mainNav = () => screen.getByRole('navigation', { name: 'Основная навигация' });
const linkNames = () =>
  within(mainNav())
    .getAllByRole('link')
    .map((link) => link.textContent);

describe('нижняя панель (до 1024 px)', () => {
  it('на телефоне показывает четыре пункта и не показывает боковое меню', () => {
    renderApp('/', { width: 390 });
    expect(linkNames()).toEqual(['Главная', 'Перевод', 'История', 'Ещё']);
    expect(screen.queryByRole('complementary')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Меню пользователя' })).not.toBeInTheDocument();
  });

  it('на планшете (1023 px) набор тот же', () => {
    renderApp('/', { width: 1023 });
    expect(linkNames()).toEqual(['Главная', 'Перевод', 'История', 'Ещё']);
  });

  it('отмечает текущий пункт', () => {
    renderApp('/history', { width: 390 });
    expect(within(mainNav()).getByRole('link', { name: 'История' })).toHaveAttribute(
      'aria-current',
      'page',
    );
    expect(within(mainNav()).getByRole('link', { name: 'Главная' })).not.toHaveAttribute(
      'aria-current',
    );
  });

  it('пункт «Ещё» активен и на вложенных экранах (уведомления, профиль)', () => {
    renderApp('/notifications', { width: 390 });
    expect(within(mainNav()).getByRole('link', { name: 'Ещё' })).toHaveAttribute(
      'aria-current',
      'page',
    );
  });

  it('переходит по пунктам', async () => {
    const user = userEvent.setup();
    renderApp('/', { width: 390 });
    await user.click(within(mainNav()).getByRole('link', { name: 'Перевод' }));
    expect(screen.getByRole('heading', { level: 1, name: 'Новый перевод' })).toBeInTheDocument();
  });
});

describe('боковое меню (от 1024 px)', () => {
  it('на 1024 px показывает меню с пунктом «Уведомления» и без «Ещё»', () => {
    renderApp('/', { width: 1024 });
    expect(linkNames()).toEqual(['Главная', 'Перевод', 'История', 'Уведомления']);
    expect(screen.getByRole('complementary')).toBeInTheDocument();
  });

  it('на 1280 и 2560 раскладка та же', () => {
    for (const width of [1280, 2560]) {
      const { unmount } = renderApp('/', { width });
      expect(linkNames()).toEqual(['Главная', 'Перевод', 'История', 'Уведомления']);
      unmount();
    }
  });

  it('внизу меню есть переключатель темы и меню пользователя', async () => {
    const user = userEvent.setup();
    renderApp('/', { width: 1280 });
    const side = screen.getByRole('complementary');
    expect(within(side).getByRole('radio', { name: 'Авто' })).toBeInTheDocument();

    await user.click(within(side).getByRole('button', { name: 'Меню пользователя' }));
    // Элементы забираются одним запросом: в jsdom анимация меню скрывает его раньше второго запроса
    // (в настоящем браузере меню остаётся открытым, это проверено отдельно).
    const items = (await screen.findAllByRole('menuitem')).map((item) => item.textContent);
    expect(items).toEqual(['Выйти']);
  });

  it('«Выйти» из меню пользователя завершает сессию и ведёт на экран входа', async () => {
    const user = userEvent.setup();
    renderApp('/', { width: 1280 });
    await user.click(screen.getByRole('button', { name: 'Меню пользователя' }));
    // Один запрос вместо поиска по имени: при нагрузке анимация меню в jsdom успевает скрыть его между повторами.
    const [logout] = await screen.findAllByRole('menuitem');
    expect(logout).toHaveTextContent('Выйти');
    await user.click(logout as HTMLElement);
    expect(
      await screen.findByRole('heading', { level: 1, name: 'С возвращением' }),
    ).toBeInTheDocument();
  });

  it('контент лежит в одном элементе main', () => {
    renderApp('/', { width: 1920 });
    expect(screen.getAllByRole('main')).toHaveLength(1);
  });
});
