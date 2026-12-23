import react from '@vitejs/plugin-react';
import { loadEnv } from 'vite';
import { defineConfig } from 'vitest/config';
import { createProxy, type ProxyEnv } from './vite/proxy.ts';

export default defineConfig(({ mode }) => {
  // Только переменные DEV_PROXY_*: они нужны серверу разработки и в код приложения не попадают.
  const env = loadEnv(mode, process.cwd(), 'DEV_PROXY_') as ProxyEnv;
  const proxy = createProxy(env);
  return {
    plugins: [react()],
    build: {
      rolldownOptions: {
        output: {
          // Библиотеки отдельными файлами: меняются редко и кэшируются браузером (и service worker в 2.17)
          // отдельно от кода приложения, а ни один файл не превышает 500 kB.
          codeSplitting: {
            groups: [
              {
                name: 'react',
                test: /node_modules[\\/](?:react|react-dom|scheduler)[\\/]/,
                priority: 40,
              },
              { name: 'mantine', test: /node_modules[\\/]@mantine[\\/]/, priority: 30 },
              { name: 'router', test: /node_modules[\\/]react-router[\\/]/, priority: 20 },
              { name: 'vendor', test: /node_modules/, priority: 10 },
            ],
          },
        },
      },
    },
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
