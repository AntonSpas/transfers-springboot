import type { TransferListItem, TransferStatus } from '../api/transfers';
import { formatMoney } from '../lib/money';

export const STATUS_LABELS: Record<TransferStatus, string> = {
  COMPLETED: 'Выполнен',
  PENDING: 'В обработке',
  FAILED: 'Отклонён',
  REVERSED: 'Возвращён',
};

/** Хвост идентификатора счёта: имён и почт контрагентов API пока не отдаёт. */
function accountTail(id: string): string {
  return `·${id.slice(-4)}`;
}

export function isOwnTransfer(item: TransferListItem, ownIds: ReadonlySet<string>): boolean {
  return ownIds.has(item.fromAccountId) && ownIds.has(item.toAccountId);
}

export function transferTitle(item: TransferListItem, ownIds: ReadonlySet<string>): string {
  if (isOwnTransfer(item, ownIds)) {
    return 'Между своими счетами';
  }
  return item.direction === 'INCOMING'
    ? `Со счёта ${accountTail(item.fromAccountId)}`
    : `На счёт ${accountTail(item.toAccountId)}`;
}

export type AmountTone = 'out' | 'in' | 'muted';

/**
 * Сумма со знаком. Отклонённый и возвращённый переводы денег не двигают (или вернули их), поэтому без знака
 * и приглушённо; у перевода между своими счетами знака тоже нет.
 */
export function transferAmount(
  item: TransferListItem,
  ownIds: ReadonlySet<string>,
): { text: string; tone: AmountTone } {
  const money = formatMoney(item.amount, item.currency);
  if (item.status === 'FAILED' || item.status === 'REVERSED') {
    return { text: money, tone: 'muted' };
  }
  if (isOwnTransfer(item, ownIds)) {
    return { text: money, tone: 'out' };
  }
  return item.direction === 'INCOMING'
    ? { text: `+${money}`, tone: 'in' }
    : { text: `−${money}`, tone: 'out' };
}
