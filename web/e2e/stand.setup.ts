import { expect, test as setup } from '@playwright/test';

/**
 * Проверка стенда до сценария, чтобы при выключенном бэкенде не ждать минутами непонятного таймаута.
 * Без входа каждый сервис отвечает 401; 5xx значит, что прокси до него не достучался.
 *
 * Стенд запускается из корня репозитория с отключёнными лимитами частоты (иначе после нескольких прогонов
 * сервер откажет в регистрации):
 *   RATE_LIMIT_ENABLED=false docker compose --profile apps up -d --build
 */
const SERVICES = [
  { name: 'account-service', method: 'POST', path: '/auth/refresh' },
  { name: 'transfer-service', method: 'GET', path: '/transfers' },
  { name: 'notification-service', method: 'GET', path: '/notifications' },
] as const;

for (const service of SERVICES) {
  setup(`${service.name} отвечает`, async ({ request }) => {
    const response = await request.fetch(service.path, {
      method: service.method,
      headers: { Accept: 'application/json' },
    });
    expect(
      response.status(),
      `${service.name} недоступен. Запустите стенд: ` +
        'RATE_LIMIT_ENABLED=false docker compose --profile apps up -d --build',
    ).toBe(401);
  });
}
