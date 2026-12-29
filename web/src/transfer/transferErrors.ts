import { describeApiError } from '../api/errorMessages';
import { ApiError, NetworkError } from '../api/errors';

const SAFE_RETRY =
  'Повторное нажатие безопасно: перевод не выполнится дважды. Если изменить счёт, получателя или сумму, это будет новый перевод.';

/**
 * Ошибки запроса на перевод. При сбое сети и ответах 5xx перевод мог быть принят, поэтому повтор безопасен
 * только с тем же ключом и теми же данными: форма их сохраняет, и в тексте об этом сказано.
 */
export function describeTransferFailure(error: unknown): string {
  if (error instanceof NetworkError) {
    return `${describeApiError(error)} ${SAFE_RETRY}`;
  }
  if (error instanceof ApiError) {
    switch (error.code) {
      case 'VALIDATION_FAILED':
        return 'Сервер не принял данные перевода. Проверьте сумму и получателя.';
      case 'SAME_ACCOUNT':
        return 'Нельзя перевести на тот же счёт. Укажите другого получателя.';
      case 'IDEMPOTENCY_KEY_REUSED':
      case 'INVALID_IDEMPOTENCY_KEY':
        return 'Не удалось отправить перевод. Нажмите кнопку ещё раз.';
      default:
        break;
    }
    // 429 тоже: повторы с тем же ключом расходуют лимит, но перевод не удваивают.
    if (error.status >= 500) {
      return `${describeApiError(error)} ${SAFE_RETRY}`;
    }
  }
  return describeApiError(error);
}

/**
 * Причина отказа из `failureReason`: это код ошибки account-service
 * (список в `AccountServiceClient` сервиса переводов).
 */
export function describeFailureReason(reason: string | null | undefined): string {
  switch (reason) {
    case 'INSUFFICIENT_FUNDS':
      return 'На счёте не хватает денег на сумму и комиссию.';
    case 'CURRENCY_MISMATCH':
      return 'Валюта счёта получателя не совпадает с валютой перевода.';
    case 'SAME_ACCOUNT':
      return 'Нельзя перевести на тот же счёт.';
    case 'INVALID_AMOUNT_PRECISION':
      return 'В сумме слишком много знаков после запятой.';
    case 'ACCOUNT_NOT_FOUND':
      return 'Один из счетов не найден.';
    case 'FORBIDDEN':
      return 'Нет доступа к счёту списания.';
    default:
      return 'Банк отклонил перевод.';
  }
}

/** Ошибки возврата. Повтор безопасен всегда: вернуть перевод дважды сервер не даст. */
export function describeReversalFailure(error: unknown): string {
  const again = 'Повторное нажатие безопасно: деньги не вернутся дважды.';
  if (error instanceof NetworkError) {
    return `${describeApiError(error)} ${again}`;
  }
  if (error instanceof ApiError) {
    switch (error.code) {
      case 'REVERSAL_INSUFFICIENT_FUNDS':
        return 'У получателя уже недостаточно денег, поэтому вернуть перевод нельзя.';
      case 'REVERSAL_WINDOW_EXPIRED':
        return 'Срок возврата истёк.';
      case 'TRANSFER_NOT_REVERSIBLE':
        return 'Этот перевод уже нельзя вернуть.';
      default:
        break;
    }
    if (error.status >= 500) {
      return `${describeApiError(error)} ${again}`;
    }
  }
  return describeApiError(error);
}

/** Короткая причина отказа для строки списка. */
export function shortFailureReason(reason: string | null | undefined): string {
  switch (reason) {
    case 'INSUFFICIENT_FUNDS':
      return 'Недостаточно средств';
    case 'CURRENCY_MISMATCH':
      return 'Не совпадает валюта';
    case 'ACCOUNT_NOT_FOUND':
      return 'Счёт не найден';
    default:
      return 'Отклонён банком';
  }
}
