import { describeApiError } from '../api/errorMessages';
import { ApiError, NetworkError } from '../api/errors';

export interface DepositFailure {
  banner?: string;
  amount?: string;
}

/**
 * Ошибки пополнения. При сбое сети и ответах 5xx операция могла пройти, поэтому повтор безопасен только
 * с тем же ключом: форма его сохраняет, и в тексте об этом сказано.
 */
export function describeDepositFailure(error: unknown): DepositFailure {
  if (error instanceof ApiError) {
    switch (error.code) {
      case 'INVALID_AMOUNT_PRECISION':
        return { amount: 'Не больше двух знаков после запятой' };
      case 'VALIDATION_FAILED':
        return { amount: 'Введите сумму больше нуля, не больше 15 цифр до запятой' };
      case 'FORBIDDEN':
      case 'ACCOUNT_NOT_FOUND':
        return { banner: 'Этот счёт недоступен. Выберите другой.' };
      case 'IDEMPOTENCY_KEY_REUSED':
      case 'INVALID_IDEMPOTENCY_KEY':
        return { banner: 'Не удалось выполнить пополнение. Нажмите кнопку ещё раз.' };
      default:
        break;
    }
    if (error.status >= 500) {
      return {
        banner: `${describeApiError(error)} Повторное нажатие безопасно: пополнение не удвоится.`,
      };
    }
  }
  if (error instanceof NetworkError) {
    return {
      banner: `${describeApiError(error)} Повторное нажатие безопасно: пополнение не удвоится.`,
    };
  }
  return { banner: describeApiError(error) };
}
