import { defineConfig, devices } from '@playwright/test';

/**
 * Сквозные тесты: настоящий браузер, собранное приложение (`vite preview`) и настоящий бэкенд из Compose.
 * Стенд запускается отдельно (см. e2e/stand.setup.ts), приложение Playwright собирает и запускает сам.
 */
const port = 4175; // не 4173, чтобы не мешал запущенный вручную preview
const baseURL = `http://localhost:${String(port)}`;

export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1,
  forbidOnly: process.env.CI !== undefined,
  // Без повторов: тест, прошедший со второй попытки, скрывал бы настоящую неполадку.
  retries: 0,
  timeout: 180_000,
  // Уведомления идут через Kafka, а страница перечитывает список раз в 15 секунд.
  expect: { timeout: 45_000 },
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL,
    locale: 'ru-RU',
    // Трасса (шаги, снимки, запросы) сохраняется только при падении: npx playwright show-report
    trace: 'retain-on-failure',
  },
  projects: [
    { name: 'stand', testMatch: /stand\.setup\.ts$/ },
    // `.e2e.ts`, чтобы Vitest не принимал эти файлы за свои тесты.
    {
      name: 'chromium',
      testMatch: /\.e2e\.ts$/,
      use: { ...devices['Desktop Chrome'] },
      dependencies: ['stand'],
    },
  ],
  webServer: {
    command: `npm run build && npm run preview -- --port ${String(port)} --strictPort`,
    url: baseURL,
    reuseExistingServer: false,
    timeout: 120_000,
    // Пустые значения сильнее `.env.local`: тесты идут по HTTP, даже если включён HTTPS для телефона.
    env: { DEV_HTTPS_CERT: '', DEV_HTTPS_KEY: '' },
  },
});
