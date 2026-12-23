/**
 * Ключ идемпотентности для одной попытки операции (пополнение, перевод). Сервер по ключу узнаёт повтор
 * и не выполняет операцию второй раз. `crypto.randomUUID` есть только в защищённом контексте (HTTPS или localhost):
 * при открытии по `http://192.168.x.x` с телефона его нет, поэтому запасной путь через `getRandomValues`,
 * который доступен всегда.
 */
export function newIdempotencyKey(cryptoImpl: Crypto = globalThis.crypto): string {
  if (typeof cryptoImpl.randomUUID === 'function') {
    return cryptoImpl.randomUUID();
  }
  const bytes = cryptoImpl.getRandomValues(new Uint8Array(16));
  // Версия 4 и вариант RFC 4122.
  bytes[6] = ((bytes[6] ?? 0) & 0x0f) | 0x40;
  bytes[8] = ((bytes[8] ?? 0) & 0x3f) | 0x80;
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}
