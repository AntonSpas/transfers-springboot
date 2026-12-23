import { render } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { QueryProvider } from '../api/QueryProvider';
import { AuthStubContext } from '../auth/authStubContext';
import { AppRoutes } from '../routes/AppRoutes';
import { ThemeProvider } from '../theme/ThemeProvider';
import { mockMatchMedia } from './matchMedia';

interface RenderAppOptions {
  /** Ширина окна в CSS-пикселях; по умолчанию 390 (телефон). */
  width?: number;
  /** Вошёл ли пользователь (заглушка сессии); по умолчанию да. */
  authenticated?: boolean;
  prefersDark?: boolean;
}

/** Рисует всё приложение по заданному адресу в памяти, с темой и заданной шириной окна. */
export function renderApp(path: string, options: RenderAppOptions = {}) {
  const { width = 390, authenticated = true, prefersDark = false } = options;
  mockMatchMedia({ width, prefersDark });
  return render(
    <ThemeProvider env="test">
      <QueryProvider>
        <AuthStubContext value={{ isAuthenticated: authenticated }}>
          <MemoryRouter initialEntries={[path]}>
            <AppRoutes />
          </MemoryRouter>
        </AuthStubContext>
      </QueryProvider>
    </ThemeProvider>,
  );
}
