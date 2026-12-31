/**
 * Деньги на клиенте это строки: арифметики над number нет (план стадии 2, п. 1). Бэкенд отдаёт и принимает
 * суммы JSON-числами, поэтому на границе с сетью два преобразования:
 *  - ответ: число в денежном поле берётся в кавычки до разбора JSON, точность не теряется;
 *  - запрос: строка суммы пишется в тело JSON-числом (так её ждёт контракт, `amount: number`).
 * Список полей совпадает с MONEY_FIELDS в scripts/generate-api.mjs.
 */
export const MONEY_FIELDS = ['amount', 'fee', 'total', 'balance', 'balanceAfter'] as const;

const MONEY_FIELD_SET: ReadonlySet<string> = new Set(MONEY_FIELDS);

/** Ключ денежного поля и число после него. Кавычки внутри строк в JSON экранированы, поэтому текст сообщений не совпадёт. */
const MONEY_NUMBER = new RegExp(
  `("(?:${MONEY_FIELDS.join('|')})"\\s*:\\s*)(-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)(?=\\s*[,}\\]])`,
  'g',
);

const MAX_EXPONENT = 30;

/** `1E+3` -> `1000`, `1.5E-2` -> `0.015`. Число без порядка возвращается как есть. */
export function toPlainDecimal(token: string): string {
  const match = /^(-?)(\d+)(?:\.(\d+))?[eE]([+-]?\d+)$/.exec(token);
  if (!match) {
    return token;
  }
  const [, sign = '', integer = '', fraction = '', exponentText = '0'] = match;
  const exponent = Number(exponentText);
  if (Math.abs(exponent) > MAX_EXPONENT) {
    return token;
  }
  const digits = integer + fraction;
  const point = integer.length + exponent;
  let plain: string;
  if (point <= 0) {
    plain = `0.${'0'.repeat(-point)}${digits}`;
  } else if (point >= digits.length) {
    plain = digits + '0'.repeat(point - digits.length);
  } else {
    plain = `${digits.slice(0, point)}.${digits.slice(point)}`;
  }
  return sign + plain.replace(/^0+(?=\d)/, '');
}

/** Ставит в кавычки числа денежных полей в тексте JSON-ответа. */
export function quoteMoneyNumbers(json: string): string {
  return json.replace(MONEY_NUMBER, (_match, prefix: string, token: string) => {
    return `${prefix}"${toPlainDecimal(token)}"`;
  });
}

/** Как на бэкенде: целая часть до 15 цифр, дробная до 4, без ведущих нулей. */
const MONEY_STRING = /^(?:0|[1-9]\d{0,14})(?:\.\d{1,4})?$/;

/**
 * JSON-тело запроса: денежные поля (строки) пишутся числом без кавычек и без потери знаков.
 * Строка, которая не похожа на сумму, это ошибка программы (ввод проверяется и нормализуется раньше).
 */
export function stringifyWithMoney(body: unknown): string {
  const nonce = Math.random().toString(36).slice(2);
  const prefix = `@@money-${nonce}:`;
  const suffix = '@@';
  const json = JSON.stringify(body, (key, value: unknown) => {
    if (!MONEY_FIELD_SET.has(key)) {
      return value;
    }
    if (typeof value !== 'string') {
      throw new TypeError(`Поле «${key}» должно быть строкой с суммой`);
    }
    if (!MONEY_STRING.test(value)) {
      throw new RangeError(`Поле «${key}» содержит недопустимую сумму`);
    }
    return `${prefix}${value}${suffix}`;
  });
  return json.replaceAll(new RegExp(`"${prefix}([0-9.]+)${suffix}"`, 'g'), '$1');
}
