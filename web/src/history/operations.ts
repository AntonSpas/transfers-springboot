import type { components } from '../api/generated/account';
import { formatDay } from '../lib/dates';
import { formatMoney } from '../lib/money';

export type Operation = components['schemas']['TransactionResponse'];
type OperationType = Operation['type'];

/**
 * Названия проводок. Имени получателя или отправителя в проводке нет (только `transferId`), комиссия отдельной
 * проводкой не пишется: сумма списания перевода уже включает её.
 */
const TITLES: Record<OperationType, string> = {
  DEPOSIT: 'Пополнение',
  TRANSFER_DEBIT: 'Перевод',
  TRANSFER_CREDIT: 'Входящий перевод',
  REVERSAL_DEBIT: 'Возврат перевода отправителю',
  REVERSAL_CREDIT: 'Возврат перевода вам',
};

const INCOMING: ReadonlySet<OperationType> = new Set([
  'DEPOSIT',
  'TRANSFER_CREDIT',
  'REVERSAL_CREDIT',
]);

export function operationTitle(type: OperationType): string {
  return TITLES[type];
}

export function isIncoming(type: OperationType): boolean {
  return INCOMING.has(type);
}

/**
 * Перевод, который можно открыть из операции. Только со стороны отправителя (списание и возврат на его счёт):
 * получателю `GET /transfers/{id}` отвечает 403.
 */
export function openableTransferId(operation: Operation): string | undefined {
  return operation.type === 'TRANSFER_DEBIT' || operation.type === 'REVERSAL_CREDIT'
    ? (operation.transferId ?? undefined)
    : undefined;
}

/** «+20 000,00 ₽» или «−5 050,00 ₽» (настоящий знак минус, не дефис). */
export function signedAmount(operation: Operation, currency: string): string {
  return `${isIncoming(operation.type) ? '+' : '−'}${formatMoney(operation.amount, currency)}`;
}

/**
 * Склеивает загруженные страницы. Если между загрузками появилась новая операция, смещение по страницам
 * сдвигается и строка приходит дважды: повторы по `id` отбрасываются.
 */
export function mergePages(pages: readonly { content: Operation[] }[]): Operation[] {
  const byId = new Map<string, Operation>();
  for (const page of pages) {
    for (const operation of page.content) {
      byId.set(operation.id, operation);
    }
  }
  return [...byId.values()];
}

export interface OperationDay {
  day: string;
  operations: Operation[];
}

/** Группы по дню в порядке сервера (новые сверху). */
export function groupByDay(operations: readonly Operation[], now?: Date): OperationDay[] {
  const groups: OperationDay[] = [];
  for (const operation of operations) {
    const day = formatDay(operation.createdAt, now);
    const last = groups.at(-1);
    if (last?.day === day) {
      last.operations.push(operation);
    } else {
      groups.push({ day, operations: [operation] });
    }
  }
  return groups;
}
