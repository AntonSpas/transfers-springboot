package io.moneyflow.account.transfer;

import io.moneyflow.account.transaction.TransactionResponse;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Ответ внутреннего API возврата. {@code amount} — сумма исходного перевода, которую вернул получатель;
 * {@code fee} — комиссия, возвращённая отправителю. Проводка {@code debit} (REVERSAL_DEBIT) — списание у получателя
 * на {@code amount}, {@code credit} (REVERSAL_CREDIT) — зачисление отправителю на {@code amount + fee}.
 */
public record InternalReversalResponse(
        UUID transferId,
        UUID fromAccountId,
        UUID toAccountId,
        UUID fromOwnerId,
        UUID toOwnerId,
        BigDecimal amount,
        BigDecimal fee,
        String currency,
        TransactionResponse debit,
        TransactionResponse credit
) {

    public static InternalReversalResponse from(ReversalOutcome outcome) {
        return new InternalReversalResponse(
                outcome.debit().getTransferId(),
                outcome.credit().getAccountId(),
                outcome.debit().getAccountId(),
                outcome.fromOwnerId(),
                outcome.toOwnerId(),
                outcome.amount(),
                outcome.fee(),
                outcome.currency(),
                TransactionResponse.from(outcome.debit()),
                TransactionResponse.from(outcome.credit()));
    }
}
