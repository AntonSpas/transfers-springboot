import { screen } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';
import { App } from './App';
import { mockMatchMedia } from './test/matchMedia';
import { renderWithTheme } from './test/renderWithTheme';

describe('App', () => {
  beforeEach(() => {
    mockMatchMedia();
  });

  it('рисует заголовок и элементы формы без ошибок', () => {
    renderWithTheme(<App />);
    expect(screen.getByRole('heading', { level: 1, name: 'Переводы' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Войти' })).toBeInTheDocument();
    expect(screen.getByLabelText('Почта')).toBeInTheDocument();
  });
});
