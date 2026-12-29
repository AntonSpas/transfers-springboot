import { describe, expect, it } from 'vitest';
import { plural } from './plural';

const forms = ['счёт', 'счёта', 'счетов'] as const;

describe('plural', () => {
  it.each([
    [0, 'счетов'],
    [1, 'счёт'],
    [2, 'счёта'],
    [4, 'счёта'],
    [5, 'счетов'],
    [11, 'счетов'],
    [12, 'счетов'],
    [14, 'счетов'],
    [21, 'счёт'],
    [22, 'счёта'],
    [25, 'счетов'],
    [101, 'счёт'],
    [111, 'счетов'],
  ])('%i → %s', (n, expected) => {
    expect(plural(n, forms)).toBe(expected);
  });
});
