import { MINOR_UNITS } from './currencies';
import { isPositiveAmount, parseAmountInput, significantDecimals } from './money';

export interface AmountCheck {
  /** Строка для API, если ввод верен. */
  amount?: string;
  /** Текст для показа под полем, если нет. */
  error?: string;
}

/** Проверка поля «Сумма» для пополнения и перевода. */
export function checkAmountField(text: string): AmountCheck {
  if (text.trim() === '') {
    return { error: 'Введите сумму' };
  }
  const amount = parseAmountInput(text);
  if (amount === undefined) {
    return { error: 'Введите сумму цифрами, например 1000 или 1000,50' };
  }
  if (!isPositiveAmount(amount)) {
    return { error: 'Сумма должна быть больше нуля' };
  }
  if (significantDecimals(amount) > MINOR_UNITS) {
    return { error: 'Не больше двух знаков после запятой' };
  }
  return { amount };
}
