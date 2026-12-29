import { describe, expect, expectTypeOf, it } from 'vitest';
import type { components as Account } from './generated/account';
import type { components as Transfer } from './generated/transfer';
import { NOTIFICATION_TYPES, type NotificationItem } from './notifications';

// Эти проверки работают на этапе `npm run typecheck`: сломается генерация или правка скрипта, не пройдёт сборка.
describe('сгенерированные типы', () => {
  it('деньги это строки, а не number', () => {
    expectTypeOf<Transfer['schemas']['TransferResponse']['amount']>().toEqualTypeOf<string>();
    expectTypeOf<Transfer['schemas']['CreateTransferRequest']['amount']>().toEqualTypeOf<string>();
    expectTypeOf<Transfer['schemas']['TransferListItem']['fee']>().toEqualTypeOf<
      string | null | undefined
    >();
    expectTypeOf<Account['schemas']['AccountResponse']['balance']>().toEqualTypeOf<string>();
    expectTypeOf<Account['schemas']['BalanceResponse']['balance']>().toEqualTypeOf<string>();
    expectTypeOf<Account['schemas']['DepositRequest']['amount']>().toEqualTypeOf<string>();
    expectTypeOf<Account['schemas']['TransactionResponse']['amount']>().toEqualTypeOf<string>();
    expectTypeOf<
      Account['schemas']['TransactionResponse']['balanceAfter']
    >().toEqualTypeOf<string>();
  });

  it('статусы, типы проводок и направление заданы перечислениями', () => {
    expectTypeOf<Transfer['schemas']['TransferResponse']['status']>().toEqualTypeOf<
      'PENDING' | 'COMPLETED' | 'FAILED' | 'REVERSED'
    >();
    expectTypeOf<Transfer['schemas']['TransferListItem']['direction']>().toEqualTypeOf<
      'OUTGOING' | 'INCOMING'
    >();
    expectTypeOf<Account['schemas']['TransactionResponse']['type']>().toEqualTypeOf<
      'DEPOSIT' | 'TRANSFER_DEBIT' | 'TRANSFER_CREDIT' | 'REVERSAL_DEBIT' | 'REVERSAL_CREDIT'
    >();
  });

  it('причина отказа, время возврата и комиссия входящего необязательны', () => {
    expectTypeOf<Transfer['schemas']['TransferResponse']['failureReason']>().toEqualTypeOf<
      string | null | undefined
    >();
    expectTypeOf<Transfer['schemas']['TransferResponse']['reversedAt']>().toEqualTypeOf<
      string | null | undefined
    >();
  });
});

describe('типы уведомлений', () => {
  it('перечисляют четыре типа из бэкенда', () => {
    expectTypeOf<NotificationItem['type']>().toEqualTypeOf<
      'TRANSFER_COMPLETED' | 'TRANSFER_SENT' | 'TRANSFER_FAILED' | 'TRANSFER_REVERSED'
    >();
    expect(NOTIFICATION_TYPES).toEqual([
      'TRANSFER_COMPLETED',
      'TRANSFER_SENT',
      'TRANSFER_FAILED',
      'TRANSFER_REVERSED',
    ]);
  });
});
