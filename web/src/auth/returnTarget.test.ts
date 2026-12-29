import { describe, expect, it } from 'vitest';
import { returnTarget } from './returnTarget';

describe('returnTarget', () => {
  it('возвращает путь и строку запроса из состояния роутера', () => {
    expect(returnTarget({ from: { pathname: '/history', search: '?tab=out' } })).toBe(
      '/history?tab=out',
    );
    expect(returnTarget({ from: { pathname: '/transfer' } })).toBe('/transfer');
  });
  it.each([
    ['нет состояния', null],
    ['пустой объект', {}],
    ['не строка', { from: { pathname: 42 } }],
    ['чужой адрес', { from: { pathname: 'https://evil.example/' } }],
    ['адрес без схемы', { from: { pathname: '//evil.example' } }],
    ['сам вход', { from: { pathname: '/login' } }],
    ['сама регистрация', { from: { pathname: '/register' } }],
  ])('%s: главная', (_name, state) => {
    expect(returnTarget(state)).toBe('/');
  });
});
