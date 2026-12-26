import { describe, expect, it } from 'vitest';
import { createTokenStore } from './tokenStore';

describe('tokenStore', () => {
  it('хранит токен только в памяти и очищается', () => {
    const store = createTokenStore();
    expect(store.get()).toBeUndefined();
    store.set('abc');
    expect(store.get()).toBe('abc');
    store.clear();
    expect(store.get()).toBeUndefined();
  });

  it('независимые хранилища не делят токен', () => {
    const a = createTokenStore();
    const b = createTokenStore();
    a.set('only-a');
    expect(b.get()).toBeUndefined();
  });
});
