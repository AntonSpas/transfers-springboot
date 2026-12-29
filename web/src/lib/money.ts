/**
 * Деньги на клиенте. Сумма всегда строка с точкой (`"1234.50"`), как её отдаёт слой API (см. api/money.ts).
 * Арифметики над `number` нет: он теряет точность на больших суммах и дробях вроде 0.1 + 0.2.
 */

/** Целая часть до 15 цифр, дробная до 4 (как на бэкенде). Без знака, пробелов и запятой. */
const AMOUNT_PATTERN = /^(?:0|[1-9]\d{0,14})(?:\.\d{1,4})?$/;

export function isAmountString(value: string): boolean {
  return AMOUNT_PATTERN.test(value);
}

/**
 * Разбирает то, что человек ввёл в поле суммы: «1 000,5», «1000.50», «1 000». Принимает запятую и точку,
 * пробелы (в том числе неразрывные) как разделители тысяч. Возвращает строку для API или undefined,
 * если ввод не сумма: пусто, минус, буквы, две запятые, больше 4 знаков после запятой, больше 15 цифр.
 * Ноль разбирается (проверка «больше нуля» отдельно: isPositiveAmount).
 */
export function parseAmountInput(text: string): string | undefined {
  const compact = text.replace(/[\s\u00a0\u202f]/g, '').replace(',', '.');
  if (compact === '' || compact === '.' || compact.includes(',')) {
    return undefined;
  }
  // «.5» и «5.» людям понятны: превращаем в «0.5» и «5».
  const withLeadingZero = compact.startsWith('.') ? `0${compact}` : compact;
  const normalized = withLeadingZero.endsWith('.') ? withLeadingZero.slice(0, -1) : withLeadingZero;
  // Лишние нули слева («007») не принимаем: это почти всегда опечатка.
  return isAmountString(normalized) ? normalized : undefined;
}

/** Строго больше нуля (сумма операции). Принимает только корректную строку суммы. */
export function isPositiveAmount(amount: string): boolean {
  return isAmountString(amount) && /[1-9]/.test(amount);
}

/** Сколько знаков после запятой в строке суммы (без нулей справа: «10.50» → 1). */
export function significantDecimals(amount: string): number {
  const fraction = amount.split('.')[1] ?? '';
  return fraction.replace(/0+$/, '').length;
}

type DecimalString = `${number}`;

function asDecimalString(amount: string): DecimalString {
  if (!isAmountString(amount)) {
    throw new Error('Некорректная сумма');
  }
  return amount as DecimalString;
}

const formatters = new Map<string, Intl.NumberFormat>();

function formatterFor(currency: string): Intl.NumberFormat {
  let formatter = formatters.get(currency);
  if (formatter === undefined) {
    formatter = new Intl.NumberFormat('ru-RU', {
      style: 'currency',
      currency,
      minimumFractionDigits: 2,
      maximumFractionDigits: 4,
    });
    formatters.set(currency, formatter);
  }
  return formatter;
}

/**
 * «128 450,00 ₽». Строка передаётся в `Intl.NumberFormat` как есть, без превращения в number:
 * движок форматирует десятичную строку точно. Код валюты из API: RUB, USD, EUR.
 */
export function formatMoney(amount: string, currency: string): string {
  return formatterFor(currency).format(asDecimalString(amount));
}

/** Только число с пробелами между тысячами, без знака валюты: «128 450,00». */
export function formatAmount(amount: string): string {
  return new Intl.NumberFormat('ru-RU', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 4,
  }).format(asDecimalString(amount));
}

const SCALE = 4;
const SCALE_FACTOR = 10n ** BigInt(SCALE);

function toUnits(amount: string): bigint {
  const [whole = '0', fraction = ''] = amount.split('.');
  return BigInt(whole) * SCALE_FACTOR + BigInt(fraction.padEnd(SCALE, '0'));
}

function fromUnits(units: bigint): string {
  const whole = units / SCALE_FACTOR;
  const fraction = (units % SCALE_FACTOR).toString().padStart(SCALE, '0').replace(/0+$/, '');
  return fraction === '' ? whole.toString() : `${whole.toString()}.${fraction}`;
}

/**
 * Сумма двух сумм без `number`: целые «десятитысячные» в BigInt. Нужна кнопкам «+1 000» в пополнении.
 * Возвращает undefined, если слагаемое не сумма или результат не помещается в формат API (15 цифр).
 */
export function addAmounts(a: string, b: string): string | undefined {
  if (!isAmountString(a) || !isAmountString(b)) {
    return undefined;
  }
  const result = fromUnits(toUnits(a) + toUnits(b));
  return isAmountString(result) ? result : undefined;
}

/** Знак валюты: «₽», «$», «€» (для подписей полей вроде «Сумма, ₽»). */
export function currencySymbol(currency: string): string {
  const part = formatterFor(currency)
    .formatToParts(0)
    .find((p) => p.type === 'currency');
  return part?.value ?? currency;
}

/** true, если `a` строго больше `b`. Сравнение без number; не суммы считаются несравнимыми (false). */
export function isGreaterAmount(a: string, b: string): boolean {
  return isAmountString(a) && isAmountString(b) && toUnits(a) > toUnits(b);
}
