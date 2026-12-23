import { describe, expect, it } from 'vitest';
import { accountLabels, splitMainAccount } from './accountLabels';

const acc = (id: string, currency: string) => ({ id, currency });

describe('accountLabels', () => {
  it('одна валюта на счёт: просто название', () => {
    const labels = accountLabels([acc('a', 'RUB'), acc('b', 'USD'), acc('c', 'EUR')]);
    expect([...labels.values()]).toEqual(['Рубли', 'Доллары', 'Евро']);
  });
  it('несколько счетов в одной валюте получают номера по порядку', () => {
    const labels = accountLabels([acc('a', 'RUB'), acc('b', 'RUB'), acc('c', 'USD')]);
    expect(labels.get('a')).toBe('Рубли · №1');
    expect(labels.get('b')).toBe('Рубли · №2');
    expect(labels.get('c')).toBe('Доллары');
  });
  it('неизвестная валюта показывается кодом', () => {
    expect(accountLabels([acc('a', 'GBP')]).get('a')).toBe('GBP');
  });
});

describe('splitMainAccount', () => {
  it('главный: первый рублёвый', () => {
    const list = [acc('u', 'USD'), acc('r1', 'RUB'), acc('r2', 'RUB')];
    const { main, others } = splitMainAccount(list);
    expect(main?.id).toBe('r1');
    expect(others.map((a) => a.id)).toEqual(['u', 'r2']);
  });
  it('без рублёвого главный первый', () => {
    expect(splitMainAccount([acc('e', 'EUR'), acc('u', 'USD')]).main?.id).toBe('e');
  });
  it('пустой список', () => {
    expect(splitMainAccount([])).toEqual({ main: undefined, others: [] });
  });
});
