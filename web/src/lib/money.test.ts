import { describe, expect, it } from 'vitest';
import {
  addAmounts,
  currencySymbol,
  formatAmount,
  formatMoney,
  isGreaterAmount,
  isAmountString,
  isPositiveAmount,
  parseAmountInput,
  significantDecimals,
} from './money';

describe('parseAmountInput', () => {
  it.each([
    ['1000', '1000'],
    ['1000.5', '1000.5'],
    ['1000,5', '1000.5'],
    ['1000,50', '1000.50'],
    ['0,01', '0.01'],
    ['0', '0'],
    ['  250  ', '250'],
    ['1 000', '1000'],
    ['1\u00a0000,5', '1000.5'],
    ['1\u202f000', '1000'],
    ['.5', '0.5'],
    [',5', '0.5'],
    ['5.', '5'],
    ['5,', '5'],
    ['123456789012345', '123456789012345'],
    ['1,2345', '1.2345'],
    ['999999999999999,9999', '999999999999999.9999'],
  ])('«%s» → %s', (input, expected) => {
    expect(parseAmountInput(input)).toBe(expected);
  });

  it.each([
    [''],
    ['   '],
    ['abc'],
    ['12abc'],
    ['-5'],
    ['−5'],
    ['+5'],
    ['1,2,3'],
    ['1.2.3'],
    ['1,000.50'],
    ['1,23456'],
    ['1234567890123456'],
    ['007'],
    ['1e5'],
    ['Infinity'],
    ['NaN'],
    ['0x10'],
    ['.'],
    [','],
  ])('«%s» не сумма', (input) => {
    expect(parseAmountInput(input)).toBeUndefined();
  });

  it('не превращает сумму в number: большие значения не теряют знаки', () => {
    expect(parseAmountInput('999999999999999,9999')).toBe('999999999999999.9999');
    expect(parseAmountInput('0,1')).toBe('0.1');
  });
});

describe('isAmountString / isPositiveAmount', () => {
  it('формат суммы API', () => {
    expect(isAmountString('10')).toBe(true);
    expect(isAmountString('10.5000')).toBe(true);
    expect(isAmountString('10,5')).toBe(false);
    expect(isAmountString('-1')).toBe(false);
    expect(isAmountString('1.')).toBe(false);
    expect(isAmountString('01')).toBe(false);
  });
  it('положительность: ноль и нули с дробью не проходят', () => {
    expect(isPositiveAmount('0')).toBe(false);
    expect(isPositiveAmount('0.00')).toBe(false);
    expect(isPositiveAmount('0.01')).toBe(true);
    expect(isPositiveAmount('100')).toBe(true);
    expect(isPositiveAmount('abc')).toBe(false);
  });
});

describe('significantDecimals', () => {
  it.each([
    ['10', 0],
    ['10.5', 1],
    ['10.50', 1],
    ['10.5000', 1],
    ['10.01', 2],
    ['10.0001', 4],
    ['10.00', 0],
  ])('%s → %i', (amount, expected) => {
    expect(significantDecimals(amount)).toBe(expected);
  });
});

describe('formatMoney', () => {
  const nbsp = '\u00a0';
  it('рубли: пробел между тысячами, запятая, символ валюты', () => {
    expect(formatMoney('128450.00', 'RUB')).toBe(`128${nbsp}450,00${nbsp}₽`);
  });
  it('доллары и евро', () => {
    expect(formatMoney('1240.50', 'USD')).toBe(`1${nbsp}240,50${nbsp}$`);
    expect(formatMoney('312', 'EUR')).toBe(`312,00${nbsp}€`);
  });
  it('копейки добавляются, лишние нули не теряются', () => {
    expect(formatMoney('0.5', 'RUB')).toBe(`0,50${nbsp}₽`);
    expect(formatMoney('0', 'RUB')).toBe(`0,00${nbsp}₽`);
  });
  it('большая сумма форматируется точно, без округления через number', () => {
    expect(formatMoney('999999999999999.99', 'RUB')).toBe(
      `999${nbsp}999${nbsp}999${nbsp}999${nbsp}999,99${nbsp}₽`,
    );
    // number превратил бы эту сумму в 1 000 000 000 000 000: точность double кончается раньше.
    expect(formatMoney('999999999999999.9999', 'RUB')).toBe(
      `999${nbsp}999${nbsp}999${nbsp}999${nbsp}999,9999${nbsp}₽`,
    );
  });
  it('знаки сверх копеек показываются (до четырёх)', () => {
    expect(formatMoney('1.2345', 'RUB')).toBe(`1,2345${nbsp}₽`);
  });
  it('некорректная строка это ошибка, а не молчаливое NaN', () => {
    expect(() => formatMoney('abc', 'RUB')).toThrow();
    expect(() => formatMoney('1,5', 'RUB')).toThrow();
    expect(() => formatMoney('', 'RUB')).toThrow();
  });
});

describe('formatAmount', () => {
  it('число без валюты', () => {
    expect(formatAmount('5000')).toBe('5\u00a0000,00');
  });
});

describe('addAmounts', () => {
  it.each([
    ['0', '1000', '1000'],
    ['20000', '1000', '21000'],
    ['0.1', '0.2', '0.3'],
    ['1.5', '1.5', '3'],
    ['10.50', '0.50', '11'],
    ['0.0001', '0.0001', '0.0002'],
    ['999999999999998', '1', '999999999999999'],
  ])('%s + %s = %s', (a, b, expected) => {
    expect(addAmounts(a, b)).toBe(expected);
  });
  it('переполнение формата и мусор: undefined', () => {
    expect(addAmounts('999999999999999', '1')).toBeUndefined();
    expect(addAmounts('abc', '1')).toBeUndefined();
    expect(addAmounts('1', '1,5')).toBeUndefined();
  });
});

describe('currencySymbol', () => {
  it('знаки валют', () => {
    expect(currencySymbol('RUB')).toBe('₽');
    expect(currencySymbol('USD')).toBe('$');
    expect(currencySymbol('EUR')).toBe('€');
  });
});

describe('isGreaterAmount', () => {
  it.each([
    ['2', '1', true],
    ['1', '1', false],
    ['1.0001', '1', true],
    ['10', '9.9999', true],
    ['0.5', '0.50', false],
    ['999999999999999.0001', '999999999999999', true],
    ['abc', '1', false],
  ])('%s > %s: %s', (a, b, expected) => {
    expect(isGreaterAmount(a, b)).toBe(expected);
  });
});
