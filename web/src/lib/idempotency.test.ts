import { describe, expect, it } from 'vitest';
import { newIdempotencyKey } from './idempotency';

const UUID_V4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

describe('newIdempotencyKey', () => {
  it('обычный путь: UUID, ключи разные, длина в пределах 100', () => {
    const keys = new Set(Array.from({ length: 50 }, () => newIdempotencyKey()));
    expect(keys.size).toBe(50);
    for (const key of keys) {
      expect(key).toMatch(UUID_V4);
      expect(key.length).toBeLessThanOrEqual(100);
    }
  });

  it('без randomUUID (HTTP по локальной сети): запасной путь тоже даёт UUID v4', () => {
    const fallback = {
      getRandomValues: ((array: Uint8Array<ArrayBuffer>) =>
        globalThis.crypto.getRandomValues(array)) as Crypto['getRandomValues'],
    } as Crypto;
    const a = newIdempotencyKey(fallback);
    const b = newIdempotencyKey(fallback);
    expect(a).toMatch(UUID_V4);
    expect(b).toMatch(UUID_V4);
    expect(a).not.toBe(b);
  });
});
