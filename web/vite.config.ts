import react from '@vitejs/plugin-react';
import { loadEnv } from 'vite';
import { defineConfig } from 'vitest/config';
import { createProxy, type ProxyEnv } from './vite/proxy';

export default defineConfig(({ mode }) => {
  // Только переменные DEV_PROXY_*: они нужны серверу разработки и в код приложения не попадают.
  const env = loadEnv(mode, process.cwd(), 'DEV_PROXY_') as ProxyEnv;
  const proxy = createProxy(env);
  return {
    plugins: [react()],
    server: { proxy },
    // Тот же прокси для `npm run preview`: им проверяется собранное приложение.
    preview: { proxy },
    test: {
      environment: 'jsdom',
      setupFiles: ['./src/test/setup.ts'],
      css: { include: [/theme\/global\.css/] },
    },
  };
});
