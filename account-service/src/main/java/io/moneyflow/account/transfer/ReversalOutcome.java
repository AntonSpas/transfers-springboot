package io.moneyflow.account.transfer;

import io.moneyflow.account.transaction.AccountTransaction;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Результат возврата перевода вместе с владельцами счетов (они нужны notification-service) и валютой счетов.
 * <p>
 * {@code debit} — списание у получателя исходного перевода (сумма перевода), {@code credit} — зачисление отправителю
 * (сумма перевода вместе с комиссией). {@code replayed} — возврат уже был сделан раньше, возвращён его сохранённый
 * результат.
 */
public record ReversalOutcome(AccountTransaction debit, AccountTransaction credit, boolean replayed,
                              UUID fromOwnerId, UUID toOwnerId, String currency) {

    /** Сумма исходного перевода: сколько получатель вернул. */
    public BigDecimal amount() {
        return debit.getAmount();
    }

    /** Комиссия исходного перевода, возвращённая отправителю: зачисление минус списание. */
    public BigDecimal fee() {
        return credit.getAmount().subtract(debit.getAmount());
    }
}
