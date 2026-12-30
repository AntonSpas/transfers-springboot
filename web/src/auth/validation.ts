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

export const NAME_MIN_LENGTH = 2;
export const NAME_MAX_LENGTH = 50;
/** Как на сервере: один алфавит, дефис, апостроф и пробел по одному и только между буквами. */
const CYRILLIC_NAME = /^[А-Яа-яЁё]+(?:[ '-][А-Яа-яЁё]+)*$/;
const LATIN_NAME = /^[A-Za-z]+(?:[ '-][A-Za-z]+)*$/;

/** Приводит имя к виду, в котором его проверит и сохранит сервер (в том числе апостроф iPhone `’`). */
export function normalizeName(raw: string): string {
  return raw.normalize('NFC').trim().replaceAll('\u2019', "'");
}

/** `name` уже приведено `normalizeName`; `empty` это текст для пустого поля. */
export function validateName(name: string, empty: string): string | undefined {
  if (name === '') {
    return empty;
  }
  if (name.length < NAME_MIN_LENGTH || name.length > NAME_MAX_LENGTH) {
    return `От ${String(NAME_MIN_LENGTH)} до ${String(NAME_MAX_LENGTH)} символов`;
  }
  if (!CYRILLIC_NAME.test(name) && !LATIN_NAME.test(name)) {
    return 'Только русские или только латинские буквы; между ними дефис, апостроф или пробел';
  }
  return undefined;
}

export const DIFFERENT_ALPHABETS = 'Имя и фамилия должны быть на одном языке';

/** Для имён, уже прошедших `validateName`. */
export function sameAlphabet(firstName: string, lastName: string): boolean {
  return CYRILLIC_NAME.test(firstName) === CYRILLIC_NAME.test(lastName);
}
