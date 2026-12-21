import { MantineProvider } from '@mantine/core';
import type { ReactNode } from 'react';
import { cssVariablesResolver, theme } from './theme';

interface ThemeProviderProps {
  children: ReactNode;
}

/**
 * Тема Mantine. Выбор светлой, тёмной или системной схемы хранится в localStorage
 * (ключ по умолчанию `mantine-color-scheme-value`); до отрисовки его применяет public/theme-init.js.
 */
export function ThemeProvider({ children }: ThemeProviderProps) {
  return (
    <MantineProvider
      theme={theme}
      cssVariablesResolver={cssVariablesResolver}
      defaultColorScheme="auto"
    >
      {children}
    </MantineProvider>
  );
}
