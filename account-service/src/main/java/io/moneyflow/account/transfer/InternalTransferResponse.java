package io.moneyflow.account.transfer;

import io.moneyflow.account.transaction.TransactionResponse;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Ответ внутреннего API перевода.
 * <p>
 * {@code amount} — сумма перевода: сколько получил получатель. {@code fee} — комиссия, которую отправитель заплатил
 * сверх суммы (0, если комиссии нет). Проводка {@code debit} ведёт списание целиком, то есть {@code amount + fee},
 * проводка {@code credit} — {@code amount}.
 */
public record InternalTransferResponse(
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

    public static InternalTransferResponse from(TransferOutcome outcome, String currency) {
        TransferResult result = outcome.result();
        return new InternalTransferResponse(
                result.debit().getTransferId(),
                result.debit().getAccountId(),
                result.credit().getAccountId(),
                outcome.fromOwnerId(),
                outcome.toOwnerId(),
                result.amount(),
                result.fee(),
                currency,
                TransactionResponse.from(result.debit()),
                TransactionResponse.from(result.credit()));
    }
}
