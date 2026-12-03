package io.moneyflow.account.ledger;

/** Вид журнала: пополнение извне или перевод между счетами клиентов. */
public enum JournalKind {
    DEPOSIT,
    TRANSFER
}
