import { currencyName } from '../lib/currencies';

interface AccountLike {
  id: string;
  currency: string;
}

/**
 * Подписи счетов: «Рубли». Если счетов в одной валюте несколько, добавляется порядковый номер «Рубли · №2».
 * Идентификатор счёта это UUID и пользователю не показывается; порядок задаёт бэкенд (валюта, время открытия, id),
 * поэтому номера стабильны, пока не открыт новый счёт той же валюты.
 */
export function accountLabels(accounts: readonly AccountLike[]): Map<string, string> {
  const totals = new Map<string, number>();
  for (const account of accounts) {
    totals.set(account.currency, (totals.get(account.currency) ?? 0) + 1);
  }
  const seen = new Map<string, number>();
  const labels = new Map<string, string>();
  for (const account of accounts) {
    const index = (seen.get(account.currency) ?? 0) + 1;
    seen.set(account.currency, index);
    const name = currencyName(account.currency);
    labels.set(
      account.id,
      (totals.get(account.currency) ?? 0) > 1 ? `${name} · №${String(index)}` : name,
    );
  }
  return labels;
}

/** Главный счёт на главной: первый рублёвый, иначе первый в списке. Остальные идут в порядке бэкенда. */
export function splitMainAccount<T extends AccountLike>(
  accounts: readonly T[],
): { main: T | undefined; others: T[] } {
  const main = accounts.find((a) => a.currency === 'RUB') ?? accounts[0];
  return { main, others: accounts.filter((a) => a !== main) };
}
