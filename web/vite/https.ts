import { readFileSync } from 'node:fs';

export interface HttpsEnv {
  DEV_HTTPS_CERT?: string;
  DEV_HTTPS_KEY?: string;
}

/**
 * HTTPS для проверки с телефона: пути к сертификату и ключу (mkcert) из `.env.local`.
 * Ничего не задано: обычный HTTP. Задано только одно: ошибка, чтобы не получить HTTP по недосмотру.
 */
export function createHttps(env: HttpsEnv): { cert: Buffer; key: Buffer } | undefined {
  const cert = env.DEV_HTTPS_CERT?.trim() ?? '';
  const key = env.DEV_HTTPS_KEY?.trim() ?? '';
  if (cert === '' && key === '') {
    return undefined;
  }
  if (cert === '' || key === '') {
    throw new Error('Задайте обе переменные: DEV_HTTPS_CERT и DEV_HTTPS_KEY (или ни одной)');
  }
  return { cert: readFileSync(cert), key: readFileSync(key) };
}
