import react from '@vitejs/plugin-react';
import { VitePWA } from 'vite-plugin-pwa';
import { loadEnv } from 'vite';
import { defineConfig } from 'vitest/config';
import { createHttps } from './vite/https.ts';
import { createProxy, type ProxyEnv } from './vite/proxy.ts';
import { pwaOptions } from './vite/pwa.ts';

export default defineConfig(({ mode }) => {
  // Только переменные DEV_PROXY_*: они нужны серверу разработки и в код приложения не попадают.
  const env = loadEnv(mode, process.cwd(), 'DEV_PROXY_') as ProxyEnv;
  const proxy = createProxy(env);
  const https = createHttps(loadEnv(mode, process.cwd(), 'DEV_HTTPS_'));
  // С сертификатом сервер открывается в локальную сеть (для телефона); без него только localhost.
  const server = { proxy, ...(https ? { https, host: true } : {}) };
  return {
    plugins: [react(), VitePWA(pwaOptions)],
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
    server,
    // Те же прокси и HTTPS для `npm run preview`: им проверяется собранное приложение и service worker.
    preview: server,
    test: {
      environment: 'jsdom',
      setupFiles: ['./src/test/setup.ts'],
      css: { include: [/theme\/global\.css/] },
    },
  };
});
