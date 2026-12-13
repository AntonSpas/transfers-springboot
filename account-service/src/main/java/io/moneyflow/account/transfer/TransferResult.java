package io.moneyflow.account.transfer;

import io.moneyflow.account.transaction.AccountTransaction;

import java.math.BigDecimal;

/**
 * Проводка списания ведёт сумму вместе с комиссией, проводка зачисления — сумму перевода.
 *
 * @param replayed true, если перевод уже был выполнен ранее и возвращён сохранённый результат
 */
public record TransferResult(AccountTransaction debit, AccountTransaction credit, boolean replayed) {

    /** Сумма перевода: сколько получил получатель. */
    public BigDecimal amount() {
        return credit.getAmount();
    }

    /** Комиссия: списание минус зачисление; берётся из сохранённых проводок, поэтому не зависит от текущей ставки. */
    public BigDecimal fee() {
        return debit.getAmount().subtract(credit.getAmount());
    }
}
