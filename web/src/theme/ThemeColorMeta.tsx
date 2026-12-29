import { useComputedColorScheme } from '@mantine/core';
import { useEffect } from 'react';
import { darkTokens, lightTokens } from './tokens';

/**
 * Цвет системной полосы (статус-бар телефона, заголовок окна установленного приложения) следует за темой
 * приложения, а не только системы. До запуска JavaScript значение ставит public/theme-init.js.
 */
export function ThemeColorMeta() {
  const scheme = useComputedColorScheme('dark', { getInitialValueInEffect: false });

  useEffect(() => {
    const tokens = scheme === 'dark' ? darkTokens : lightTokens;
    document
      .querySelector('meta[name="theme-color"]')
      ?.setAttribute('content', tokens['--app-bg'] ?? '');
  }, [scheme]);

  return null;
}
