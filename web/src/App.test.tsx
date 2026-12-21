import { render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';
import { App } from './App';
import { mockMatchMedia } from './test/matchMedia';
import { ThemeProvider } from './theme/ThemeProvider';

describe('App', () => {
  beforeEach(() => {
    mockMatchMedia({ width: 390 });
  });

  it('рисует главную страницу с нижней панелью без ошибок', () => {
    render(
      <ThemeProvider>
        <App />
      </ThemeProvider>,
    );
    expect(screen.getByRole('heading', { level: 1, name: 'Главная' })).toBeInTheDocument();
    expect(screen.getByRole('navigation', { name: 'Основная навигация' })).toBeInTheDocument();
  });
});
