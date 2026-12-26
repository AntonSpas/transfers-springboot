import { describe, expect, it } from 'vitest';
import { formatDay, formatTime } from '../lib/dates';
import { groupByDay, mergePages, operationTitle, signedAmount, type Operation } from './operations';

/** Локальное время устройства: тест не зависит от часового пояса машины. */
const at = (year: number, month: number, day: number, hour = 12, minute = 0) =>
  new Date(year, month - 1, day, hour, minute).toISOString();

const op = (id: string, over: Partial<Operation> = {}): Operation => ({
  id,
  accountId: 'a1',
  type: 'DEPOSIT',
  amount: '100',
  balanceAfter: '100',
  createdAt: at(2026, 12, 20),
  ...over,
});

const now = new Date(2026, 11, 23);

describe('даты', () => {
  it('день без года для текущего года и с годом для прошлого', () => {
    expect(formatDay(at(2026, 12, 20), now)).toBe('20 декабря');
    expect(formatDay(at(2025, 12, 20), now)).toBe('20 декабря 2025 г.');
  });
  it('время часы:минуты', () => {
    expect(formatTime(at(2026, 12, 20, 9, 5))).toBe('09:05');
  });
});

describe('названия и знаки', () => {
  it.each([
    ['DEPOSIT', 'Пополнение', '+'],
    ['TRANSFER_DEBIT', 'Перевод', '−'],
    ['TRANSFER_CREDIT', 'Входящий перевод', '+'],
    ['REVERSAL_DEBIT', 'Возврат перевода отправителю', '−'],
    ['REVERSAL_CREDIT', 'Возврат перевода вам', '+'],
  ] as const)('%s', (type, title, sign) => {
    expect(operationTitle(type)).toBe(title);
    expect(signedAmount(op('1', { type, amount: '5050' }), 'RUB')).toBe(
      `${sign}5\u00a0050,00\u00a0₽`,
    );
  });
});

describe('mergePages', () => {
  it('склеивает страницы и отбрасывает повторы по id, порядок сервера сохраняется', () => {
    const merged = mergePages([{ content: [op('3'), op('2')] }, { content: [op('2'), op('1')] }]);
    expect(merged.map((o) => o.id)).toEqual(['3', '2', '1']);
  });
});

describe('groupByDay', () => {
  it('группирует соседние операции одного дня', () => {
    const groups = groupByDay(
      [
        op('1', { createdAt: at(2026, 12, 20, 23, 59) }),
        op('2', { createdAt: at(2026, 12, 20, 0, 1) }),
        op('3', { createdAt: at(2026, 12, 19) }),
      ],
      now,
    );
    expect(groups.map((g) => [g.day, g.operations.map((o) => o.id)])).toEqual([
      ['20 декабря', ['1', '2']],
      ['19 декабря', ['3']],
    ]);
  });
  it('пустой список', () => {
    expect(groupByDay([], now)).toEqual([]);
  });
});
