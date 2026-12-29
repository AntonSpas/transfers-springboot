import { describe, expect, it } from 'vitest';
import { quoteMoneyNumbers, stringifyWithMoney, toPlainDecimal } from './money';

describe('quoteMoneyNumbers (ответ: числа в кавычки)', () => {
  it('сохраняет знаки как есть, включая нули на конце', () => {
    expect(quoteMoneyNumbers('{"id":"a","balance":1234.50,"currency":"RUB"}')).toBe(
      '{"id":"a","balance":"1234.50","currency":"RUB"}',
    );
  });

  it('не теряет точность на длинных суммах (15 цифр и 4 знака)', () => {
    const text = '{"amount":999999999999999.9999,"balanceAfter":0.0001}';
    expect(JSON.parse(quoteMoneyNumbers(text))).toEqual({
      amount: '999999999999999.9999',
      balanceAfter: '0.0001',
    });
  });

  it('обрабатывает массивы и вложенные объекты, все четыре поля', () => {
    const text =
      '{"content":[{"amount":10,"fee":0.5,"direction":"OUTGOING"},{"amount":7,"fee":null}],"totalElements":2}';
    expect(JSON.parse(quoteMoneyNumbers(text))).toEqual({
      content: [
        { amount: '10', fee: '0.5', direction: 'OUTGOING' },
        { amount: '7', fee: null },
      ],
      totalElements: 2,
    });
    expect(JSON.parse(quoteMoneyNumbers('[{"balance":3.10}]'))).toEqual([{ balance: '3.10' }]);
  });

  it('не трогает остальные числа: страницы, размеры, статус', () => {
    const text = '{"page":0,"size":20,"totalElements":105,"totalPages":6,"status":200}';
    expect(quoteMoneyNumbers(text)).toBe(text);
  });

  it('не трогает значения, которые уже строки или null', () => {
    const text = '{"amount":"5.00","fee":null,"balance":"7"}';
    expect(quoteMoneyNumbers(text)).toBe(text);
  });

  it('не принимает текст внутри строки за денежное поле', () => {
    const text = JSON.stringify({ message: 'поле "amount": 5, поле "fee": 1', amount: 3 });
    const parsed = JSON.parse(quoteMoneyNumbers(text)) as { message: string; amount: string };
    expect(parsed.message).toBe('поле "amount": 5, поле "fee": 1');
    expect(parsed.amount).toBe('3');
  });

  it('разворачивает научную запись, если бэкенд её пришлёт', () => {
    expect(JSON.parse(quoteMoneyNumbers('{"amount":1E+3,"fee":1.5E-2}'))).toEqual({
      amount: '1000',
      fee: '0.015',
    });
  });

  it('понимает пробелы вокруг двоеточия и отрицательные числа', () => {
    expect(JSON.parse(quoteMoneyNumbers('{ "balanceAfter" : -12.5 }'))).toEqual({
      balanceAfter: '-12.5',
    });
  });
});

describe('toPlainDecimal', () => {
  it.each([
    ['1E+3', '1000'],
    ['1.5E-2', '0.015'],
    ['12.34E2', '1234'],
    ['12.34E1', '123.4'],
    ['0E-4', '0.0000'],
    ['-2.5E+1', '-25'],
    ['100.50', '100.50'],
    ['7', '7'],
  ])('%s -> %s', (input, expected) => {
    expect(toPlainDecimal(input)).toBe(expected);
  });

  it('не раздувает строку при чудовищном порядке', () => {
    expect(toPlainDecimal('1E+999999')).toBe('1E+999999');
  });
});

describe('stringifyWithMoney (запрос: строка в число)', () => {
  it('пишет сумму числом без кавычек и сохраняет нули', () => {
    expect(stringifyWithMoney({ amount: '100.50' })).toBe('{"amount":100.50}');
    expect(stringifyWithMoney({ amount: '10' })).toBe('{"amount":10}');
    expect(stringifyWithMoney({ amount: '0.0001' })).toBe('{"amount":0.0001}');
  });

  it('остальные поля остаются как были', () => {
    const body = { fromAccountId: 'a', toAccountId: 'b', amount: '12.5', currency: 'RUB' };
    expect(stringifyWithMoney(body)).toBe(
      '{"fromAccountId":"a","toAccountId":"b","amount":12.5,"currency":"RUB"}',
    );
  });

  it('тело без денежных полей сериализуется обычным образом', () => {
    expect(stringifyWithMoney({ email: 'a@example.com', password: 'x"y' })).toBe(
      JSON.stringify({ email: 'a@example.com', password: 'x"y' }),
    );
  });

  it.each(['', '1,5', '-1', '007', '1.', '.5', '1.23456', '1e3', ' 5', '5 ', '1234567890123456'])(
    'отвергает недопустимую сумму «%s»',
    (amount) => {
      expect(() => stringifyWithMoney({ amount })).toThrow(RangeError);
    },
  );

  it('требует строку: number в денежном поле это ошибка программы', () => {
    expect(() => stringifyWithMoney({ amount: 5 })).toThrow(TypeError);
  });

  it('текст, похожий на служебную метку, в других полях не меняется', () => {
    const body = { note: '@@money-abc:1@@', amount: '2' };
    expect(stringifyWithMoney(body)).toBe('{"note":"@@money-abc:1@@","amount":2}');
  });
});
