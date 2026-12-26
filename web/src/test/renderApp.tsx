import { QueryClient } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { vi } from 'vitest';
import { QueryProvider } from '../api/QueryProvider';
import { createTokenStore } from '../api/tokenStore';
import { SessionProvider } from '../auth/SessionProvider';
import { createSessionService, type SessionService } from '../auth/sessionService';
import { AppRoutes } from '../routes/AppRoutes';
import { ThemeProvider } from '../theme/ThemeProvider';
import { jsonText } from './mockFetch';
import { mockMatchMedia } from './matchMedia';

interface RenderAppOptions {
  /** Ширина окна в CSS-пикселях; по умолчанию 390 (телефон). */
  width?: number;
  /** Вошёл ли пользователь; по умолчанию да. */
  authenticated?: boolean;
  /** Почта текущего входа (если не задана, как после перезагрузки страницы). */
  email?: string;
  prefersDark?: boolean;
  /** Подмена сети: заменяет глобальный fetch на время теста. По умолчанию счетов нет, выход успешен. */
  fetchImpl?: typeof fetch;
  /**
   * Готовая сессия вместо новой. Нужна тестам, где 401 от `api` должен дойти до сессии:
   * `api` из src/api/instance всегда связан с одиночкой `session` оттуда.
   */
  service?: SessionService;
}

const defaultFetch: typeof fetch = (input) => {
  const request = new Request(input);
  if (new URL(request.url).pathname === '/auth/logout') {
    return Promise.resolve(new Response(null, { status: 204 }));
  }
  if (new URL(request.url).pathname === '/transfers') {
    return Promise.resolve(
      jsonText('{"content":[],"page":0,"size":20,"totalElements":0,"totalPages":0}'),
    );
  }
  return Promise.resolve(jsonText('[]'));
};

/** Рисует всё приложение по заданному адресу в памяти, с темой, сессией и заданной шириной окна. */
export function renderApp(path: string, options: RenderAppOptions = {}) {
  const { width = 390, authenticated = true, prefersDark = false, email } = options;
  mockMatchMedia({ width, prefersDark });
  vi.stubGlobal('fetch', options.fetchImpl ?? defaultFetch);
  const service =
    options.service ??
    createSessionService({
      tokenStore: createTokenStore(),
      baseUrl: 'http://localhost',
      initialStatus: authenticated ? 'authenticated' : 'anonymous',
    });
  if (authenticated && options.service === undefined) {
    service.signIn('test-token', email);
  }
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const result = render(
    <ThemeProvider env="test">
      <QueryProvider client={client}>
        <SessionProvider service={service}>
          <MemoryRouter initialEntries={[path]}>
            <AppRoutes />
          </MemoryRouter>
        </SessionProvider>
      </QueryProvider>
    </ThemeProvider>,
  );
  return { ...result, service, queryClient: client };
}
