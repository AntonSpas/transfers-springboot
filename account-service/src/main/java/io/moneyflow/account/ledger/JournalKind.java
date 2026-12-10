package io.moneyflow.account.ledger;

/** Вид журнала: пополнение извне, перевод между счетами клиентов или возврат перевода. */
public enum JournalKind {
    DEPOSIT,
    TRANSFER,
    REVERSAL
}
