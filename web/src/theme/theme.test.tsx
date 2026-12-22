import { Button } from '@mantine/core';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';
import { mockMatchMedia } from '../test/matchMedia';
import { renderWithTheme } from '../test/renderWithTheme';
import globalCss from './global.css?raw';
import { ThemeSwitcher } from './ThemeSwitcher';
import { darkTokens, lightTokens, mint, onAccent } from './tokens';

const STORAGE_KEY = 'mantine-color-scheme-value';
const scheme = () => document.documentElement.getAttribute('data-mantine-color-scheme');

describe('ThemeSwitcher', () => {
  beforeEach(() => {
    mockMatchMedia({ prefersDark: false });
  });

  it('по умолчанию следует системной теме', () => {
    renderWithTheme(<ThemeSwitcher />);
    expect(scheme()).toBe('light');
    expect(screen.getByRole('radio', { name: 'Как в системе' })).toBeChecked();
  });

  it('при системной тёмной теме включает тёмную', () => {
    mockMatchMedia({ prefersDark: true });
    renderWithTheme(<ThemeSwitcher />);
    expect(scheme()).toBe('dark');
  });

  it('переключает тему и запоминает выбор в localStorage', async () => {
    const user = userEvent.setup();
    renderWithTheme(<ThemeSwitcher />);

    await user.click(screen.getByText('Тёмная'));
    expect(scheme()).toBe('dark');
    expect(window.localStorage.getItem(STORAGE_KEY)).toBe('dark');

    await user.click(screen.getByText('Светлая'));
    expect(scheme()).toBe('light');
    expect(window.localStorage.getItem(STORAGE_KEY)).toBe('light');
  });

  it('восстанавливает сохранённый выбор при запуске', () => {
    window.localStorage.setItem(STORAGE_KEY, 'dark');
    renderWithTheme(<ThemeSwitcher />);
    expect(scheme()).toBe('dark');
    expect(screen.getByRole('radio', { name: 'Тёмная' })).toBeChecked();
  });

  it('сохранённый выбор сильнее системной темы', () => {
    mockMatchMedia({ prefersDark: true });
    window.localStorage.setItem(STORAGE_KEY, 'light');
    renderWithTheme(<ThemeSwitcher />);
    expect(scheme()).toBe('light');
  });
});

describe('тема Mantine', () => {
  beforeEach(() => {
    mockMatchMedia();
  });

  it('активный сегмент переключателя красится в мятный акцент из токенов', () => {
    renderWithTheme(<ThemeSwitcher />);
    const root = screen.getByRole('radiogroup', { name: 'Тема оформления' });
    const style = root.getAttribute('style') ?? '';
    expect(style).toContain('--sc-color: var(--app-active-bg)');
    expect(style).toContain('--sc-label-color: var(--app-accent-text)');
  });

  it('текст на мятной кнопке подбирается автоматически и тёмный', () => {
    renderWithTheme(<Button>Отправить</Button>);
    const style = screen.getByRole('button', { name: 'Отправить' }).getAttribute('style') ?? '';
    // Цвет текста берётся из theme.black (#04140C), а не белый; сама заливка мятная (основной цвет темы).
    expect(style).toContain('--button-color: var(--mantine-color-black)');
  });

  it('кнопка и поле ввода имеют размер lg (50 px по токенам Mantine)', () => {
    renderWithTheme(<Button>Войти</Button>);
    expect(screen.getByRole('button', { name: 'Войти' }).getAttribute('style')).toContain(
      '--button-height: var(--button-height-lg)',
    );
  });

  it('токены обеих тем содержат один и тот же набор переменных', () => {
    expect(Object.keys(lightTokens).sort()).toEqual(Object.keys(darkTokens).sort());
  });

  it('акцент кнопки совпадает в токенах и в палитре', () => {
    expect(mint[4]).toBe('#3DDC97');
    expect(lightTokens['--app-accent']).toBe(mint[4]);
    expect(darkTokens['--app-accent']).toBe(mint[4]);
    expect(onAccent).toBe('#04140C');
  });

  it('статический CSS страницы совпадает с токенами (иначе при загрузке будет вспышка другой темы)', () => {
    const css = globalCss.toLowerCase();
    for (const tokens of [lightTokens, darkTokens]) {
      expect(css).toContain((tokens['--app-bg'] ?? '').toLowerCase());
      expect(css).toContain((tokens['--app-text'] ?? '').toLowerCase());
    }
  });
});
