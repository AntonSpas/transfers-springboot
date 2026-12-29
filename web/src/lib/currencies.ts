/** Валюты, которые открываются в интерфейсе. Список на бэкенде: таблица `currencies` (RUB, USD, EUR). */
export const SUPPORTED_CURRENCIES = ['RUB', 'USD', 'EUR'] as const;
export type SupportedCurrency = (typeof SUPPORTED_CURRENCIES)[number];

const NAMES: Record<string, string> = {
  RUB: 'Рубли',
  USD: 'Доллары',
  EUR: 'Евро',
};

/** «Рубли», «Доллары», «Евро»; неизвестную валюту показываем её кодом. */
export function currencyName(code: string): string {
  return NAMES[code] ?? code;
}

/** «рубли», «доллары», «евро»: для подписей вроде «Счёт найден · рубли». */
export function currencyNameLower(code: string): string {
  const name = currencyName(code);
  return name === code ? code : name.toLowerCase();
}

/** Знаков после запятой у всех открываемых валют (`minor_units` на бэкенде: у RUB, USD и EUR два). */
export const MINOR_UNITS = 2;
