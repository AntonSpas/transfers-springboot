import type { TransferListItem, TransferStatus } from '../api/transfers';
import { formatMoney } from '../lib/money';

export const STATUS_LABELS: Record<TransferStatus, string> = {
  COMPLETED: 'Выполнен',
  PENDING: 'В обработке',
  FAILED: 'Отклонён',
  REVERSED: 'Возвращён',
};

/** Хвост идентификатора счёта: замена имени, когда его нет (почты контрагентов API не отдаёт). */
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
    ? (item.senderName ?? `Со счёта ${accountTail(item.fromAccountId)}`)
    : (item.recipientName ?? `На счёт ${accountTail(item.toAccountId)}`);
}

/**
 * Пометка «Входящий» у строки с именем отправителя: само имя направления не показывает, а у возвращённого
 * перевода нет и знака перед суммой. Без имени направление уже сказано в названии («Со счёта ·1234»).
 */
export function isNamedIncoming(item: TransferListItem, ownIds: ReadonlySet<string>): boolean {
  return item.direction === 'INCOMING' && item.senderName != null && !isOwnTransfer(item, ownIds);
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
