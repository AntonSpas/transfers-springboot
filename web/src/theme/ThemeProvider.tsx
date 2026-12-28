import { MantineProvider } from '@mantine/core';
import type { ReactNode } from 'react';
import { cssVariablesResolver, theme } from './theme';
import { ThemeColorMeta } from './ThemeColorMeta';

interface ThemeProviderProps {
  children: ReactNode;
  /** `test` отключает анимации и порталы Mantine: в тестах меню не должно исчезать посреди проверки. */
  env?: 'default' | 'test';
}

/**
 * Тема Mantine. Выбор светлой, тёмной или системной схемы хранится в localStorage
 * (ключ по умолчанию `mantine-color-scheme-value`); до отрисовки его применяет public/theme-init.js.
 */
export function ThemeProvider({ children, env = 'default' }: ThemeProviderProps) {
  return (
    <MantineProvider
      theme={theme}
      cssVariablesResolver={cssVariablesResolver}
      defaultColorScheme="auto"
      env={env}
    >
      <ThemeColorMeta />
      {children}
    </MantineProvider>
  );
}
