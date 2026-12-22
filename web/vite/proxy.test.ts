import { describe, expect, it } from 'vitest';
import { bypassPageNavigation, createProxy, DEFAULT_TARGETS } from './proxy';

describe('прокси Vite', () => {
  it('отправляет пути на нужные сервисы без изменения', () => {
    const proxy = createProxy();
    expect(proxy['/auth']?.target).toBe('http://localhost:8081');
    expect(proxy['/accounts']?.target).toBe('http://localhost:8081');
    expect(proxy['/transfers']?.target).toBe('http://localhost:8082');
    expect(proxy['/notifications']?.target).toBe('http://localhost:8083');
  });

  it('содержит ровно четыре префикса и не меняет путь (нужно для cookie Path=/auth)', () => {
    const proxy = createProxy();
    expect(Object.keys(proxy).sort()).toEqual([
      '/accounts',
      '/auth',
      '/notifications',
      '/transfers',
    ]);
    for (const options of Object.values(proxy)) {
      expect(options.rewrite).toBeUndefined();
      expect(options.changeOrigin).toBe(false);
    }
  });

  it('берёт адреса из переменных окружения и убирает завершающий слэш', () => {
    const proxy = createProxy({
      DEV_PROXY_ACCOUNT_URL: 'http://127.0.0.1:9001/',
      DEV_PROXY_TRANSFER_URL: 'http://backend:9002',
      DEV_PROXY_NOTIFICATION_URL: 'http://backend:9003///',
    });
    expect(proxy['/auth']?.target).toBe('http://127.0.0.1:9001');
    expect(proxy['/accounts']?.target).toBe('http://127.0.0.1:9001');
    expect(proxy['/transfers']?.target).toBe('http://backend:9002');
    expect(proxy['/notifications']?.target).toBe('http://backend:9003');
  });

  it('пустое значение переменной равно «не задано»', () => {
    const proxy = createProxy({ DEV_PROXY_ACCOUNT_URL: '  ', DEV_PROXY_TRANSFER_URL: '' });
    expect(proxy['/accounts']?.target).toBe(DEFAULT_TARGETS.account);
    expect(proxy['/transfers']?.target).toBe(DEFAULT_TARGETS.transfer);
  });
});

describe('переход по адресу в браузере', () => {
  it('страницу приложения (text/html) отдаёт приложению, а не бэкенду', () => {
    const accept = 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8';
    expect(bypassPageNavigation({ headers: { accept } })).toBe('/index.html');
  });

  it('запросы данных (fetch) идут в бэкенд', () => {
    expect(bypassPageNavigation({ headers: { accept: 'application/json' } })).toBeUndefined();
    expect(bypassPageNavigation({ headers: { accept: '*/*' } })).toBeUndefined();
    expect(bypassPageNavigation({ headers: {} })).toBeUndefined();
  });

  it('прокси каждого префикса использует эту проверку', () => {
    for (const options of Object.values(createProxy())) {
      expect(options.bypass).toBe(bypassPageNavigation);
    }
  });
});
