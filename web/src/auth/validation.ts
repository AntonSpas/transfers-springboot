/** Проверки полей входа и регистрации на клиенте. Сервер проверяет то же самое, это только быстрая подсказка. */

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const EMAIL_MAX_LENGTH = 255;
export const PASSWORD_MIN_LENGTH = 8;
export const PASSWORD_MAX_LENGTH = 72;
/** BCrypt учитывает только первые 72 байта пароля, сервер отклоняет длиннее (INVALID_PASSWORD). */
export const PASSWORD_MAX_BYTES = 72;

/** Текст ошибки или undefined, если поле верно. Пробелы по краям почты отбрасываются до вызова. */
export function validateEmail(email: string): string | undefined {
  if (email === '') {
    return 'Введите почту';
  }
  if (email.length > EMAIL_MAX_LENGTH || !EMAIL_PATTERN.test(email)) {
    return 'Проверьте адрес почты';
  }
  return undefined;
}

export function validateLoginPassword(password: string): string | undefined {
  return password === '' ? 'Введите пароль' : undefined;
}

export function validateNewPassword(password: string): string | undefined {
  if (password === '') {
    return 'Придумайте пароль';
  }
  if (password.length < PASSWORD_MIN_LENGTH) {
    return `Не короче ${String(PASSWORD_MIN_LENGTH)} символов`;
  }
  if (
    password.length > PASSWORD_MAX_LENGTH ||
    new TextEncoder().encode(password).length > PASSWORD_MAX_BYTES
  ) {
    return `Не длиннее ${String(PASSWORD_MAX_BYTES)} байт: сократите пароль`;
  }
  return undefined;
}
