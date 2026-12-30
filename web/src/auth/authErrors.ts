import { describeApiError, formatWaitWords } from '../api/errorMessages';
import { ApiError } from '../api/errors';
import { DIFFERENT_ALPHABETS } from './validation';

/** Что показать на форме: общая плашка и/или ошибки под полями. */
export interface FormFailure {
  banner?: string;
  email?: string;
  password?: string;
  firstName?: string;
  lastName?: string;
}

function rateLimited(error: ApiError, what: string): string {
  return error.retryAfter === undefined
    ? `Слишком много попыток ${what}. Повторите позже.`
    : `Слишком много попыток ${what}. Повторите через ${formatWaitWords(error.retryAfter)}.`;
}

/** Ошибки входа. Текст сервера не показывается; неверная почта и неверный пароль не различаются. */
export function describeLoginFailure(error: unknown): FormFailure {
  if (error instanceof ApiError) {
    if (error.code === 'INVALID_CREDENTIALS') {
      return { banner: 'Неверная почта или пароль.' };
    }
    if (error.code === 'RATE_LIMITED' || error.status === 429) {
      return { banner: rateLimited(error, 'входа') };
    }
  }
  return { banner: describeApiError(error) };
}

/** Ошибки регистрации: «почта занята» и «пароль не подходит» показываются под своим полем. */
export function describeRegisterFailure(error: unknown): FormFailure {
  if (error instanceof ApiError) {
    if (error.code === 'EMAIL_ALREADY_REGISTERED') {
      return { email: 'Эта почта уже зарегистрирована. Войдите или укажите другую.' };
    }
    if (error.code === 'INVALID_PASSWORD') {
      return { password: 'Пароль не подходит. Сократите его и попробуйте снова.' };
    }
    if (error.code === 'INVALID_NAME') {
      return { lastName: DIFFERENT_ALPHABETS };
    }
    if (error.code === 'VALIDATION_FAILED') {
      const failure: FormFailure = {};
      for (const violation of error.violations) {
        if (violation.field === 'email') {
          failure.email = 'Проверьте адрес почты';
        } else if (violation.field === 'password') {
          failure.password = 'Пароль не подходит: от 8 до 72 символов';
        } else if (violation.field === 'firstName') {
          failure.firstName = 'Проверьте имя';
        } else if (violation.field === 'lastName') {
          failure.lastName = 'Проверьте фамилию';
        }
      }
      return Object.keys(failure).length > 0 ? failure : { banner: 'Проверьте введённые данные.' };
    }
    if (error.code === 'RATE_LIMITED' || error.status === 429) {
      return { banner: rateLimited(error, 'регистрации') };
    }
  }
  return { banner: describeApiError(error) };
}
