package io.moneyflow.account.ledger;

/** Системные счета ledger. Строк в {@code accounts} у них нет, поэтому блокировки на них не возникает. */
public enum SystemAccount {
    /** Источник денег при пополнении: пополнение дебетует его и кредитует счёт клиента. */
    EXTERNAL_FUNDING
}
