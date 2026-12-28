import type { VitePWAOptions } from 'vite-plugin-pwa';

/**
 * PWA: манифест для установки на экран телефона и service worker.
 *
 * Кэшируются только файлы самого приложения, известные на момент сборки (precache). Правил для запросов
 * во время работы (runtimeCaching) нет и быть не должно: деньги, счета и токены всегда идут в сеть.
 * Переход по адресу (открытие или обновление страницы) получает index.html из кэша, поэтому без сети
 * открывается приложение с экраном «нет связи», а не белая страница. Запросы данных (fetch) это не
 * затрагивает: они не являются переходом по адресу.
 */
export const pwaOptions: Partial<VitePWAOptions> = {
  // Новая версия ждёт согласия пользователя (src/pwa/UpdatePrompt.tsx).
  registerType: 'prompt',
  injectRegister: false,
  // Значки и так попадают в кэш по globPatterns, второй раз их добавлять не нужно.
  includeManifestIcons: false,
  manifest: {
    id: '/',
    name: 'Transfers',
    short_name: 'Transfers',
    description: 'Переводы между счетами',
    lang: 'ru',
    start_url: '/',
    scope: '/',
    display: 'standalone',
    // --app-bg тёмной темы: цвет заставки при запуске.
    background_color: '#0B0F14',
    theme_color: '#0B0F14',
    icons: [
      { src: '/icons/icon-192.png', sizes: '192x192', type: 'image/png' },
      { src: '/icons/icon-512.png', sizes: '512x512', type: 'image/png' },
      {
        src: '/icons/icon-maskable-512.png',
        sizes: '512x512',
        type: 'image/png',
        purpose: 'maskable',
      },
    ],
  },
  workbox: {
    globPatterns: ['**/*.{js,css,html,svg,png,woff2}'],
    // Начертания для языков, которых в интерфейсе нет, заранее не скачиваются.
    globIgnores: ['**/*-{greek,greek-ext,vietnamese,cyrillic-ext}-*.woff2'],
    navigateFallback: 'index.html',
    cleanupOutdatedCaches: true,
  },
};
