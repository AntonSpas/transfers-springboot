import { describe, expect, it } from 'vitest';
import { createHttps } from './https.ts';

describe('HTTPS для проверки с телефона', () => {
  it('без переменных остаётся HTTP', () => {
    expect(createHttps({})).toBeUndefined();
    expect(createHttps({ DEV_HTTPS_CERT: ' ', DEV_HTTPS_KEY: '' })).toBeUndefined();
  });

  it('только одна из двух переменных: понятная ошибка', () => {
    expect(() => createHttps({ DEV_HTTPS_CERT: 'cert.pem' })).toThrow(/обе переменные/);
    expect(() => createHttps({ DEV_HTTPS_KEY: 'key.pem' })).toThrow(/обе переменные/);
  });
});
