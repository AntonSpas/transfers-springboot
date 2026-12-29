import { describe, expect, it } from 'vitest';
import { validateEmail, validateLoginPassword, validateNewPassword } from './validation';

describe('validateEmail', () => {
  it('пустая почта', () => {
    expect(validateEmail('')).toBe('Введите почту');
  });
  it.each(['anna', 'anna@', '@example.com', 'anna@example', 'an na@example.com', 'a@b@c.ru'])(
    '«%s» не похожа на почту',
    (value) => {
      expect(validateEmail(value)).toBe('Проверьте адрес почты');
    },
  );
  it('длиннее 255 символов', () => {
    expect(validateEmail(`${'a'.repeat(250)}@example.com`)).toBe('Проверьте адрес почты');
  });
  it('обычный адрес подходит', () => {
    expect(validateEmail('anna@example.com')).toBeUndefined();
    expect(validateEmail('anna.petrova+test@mail.example.org')).toBeUndefined();
  });
});

describe('validateLoginPassword', () => {
  it('при входе проверяется только непустота: правила длины знает сервер', () => {
    expect(validateLoginPassword('')).toBe('Введите пароль');
    expect(validateLoginPassword('a')).toBeUndefined();
  });
});

describe('validateNewPassword', () => {
  it('пустой, короткий, нормальный', () => {
    expect(validateNewPassword('')).toBe('Придумайте пароль');
    expect(validateNewPassword('1234567')).toBe('Не короче 8 символов');
    expect(validateNewPassword('12345678')).toBeUndefined();
    expect(validateNewPassword('a'.repeat(72))).toBeUndefined();
  });
  it('длиннее 72 символов', () => {
    expect(validateNewPassword('a'.repeat(73))).toMatch(/Не длиннее 72 байт/);
  });
  it('72 символа кириллицы это 144 байта: сервер отклонил бы', () => {
    expect(validateNewPassword('я'.repeat(36))).toBeUndefined();
    expect(validateNewPassword('я'.repeat(37))).toMatch(/Не длиннее 72 байт/);
  });
});
