import { render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';
import { App } from './App';
import { QueryProvider } from './api/QueryProvider';
import { createTokenStore } from './api/tokenStore';
import { SessionProvider } from './auth/SessionProvider';
import { createSessionService } from './auth/sessionService';
import { mockMatchMedia } from './test/matchMedia';
import { ThemeProvider } from './theme/ThemeProvider';

describe('App', () => {
  beforeEach(() => {
    mockMatchMedia({ width: 390 });
  });

  it('рисует главную страницу с нижней панелью без ошибок', () => {
    const service = createSessionService({
      tokenStore: createTokenStore(),
      baseUrl: 'http://localhost',
      initialStatus: 'authenticated',
    });
    render(
      <ThemeProvider env="test">
        <QueryProvider>
          <SessionProvider service={service}>
            <App />
          </SessionProvider>
        </QueryProvider>
      </ThemeProvider>,
    );
    expect(screen.getByRole('heading', { level: 1, name: 'Главная' })).toBeInTheDocument();
    expect(screen.getByRole('navigation', { name: 'Основная навигация' })).toBeInTheDocument();
  });
});
