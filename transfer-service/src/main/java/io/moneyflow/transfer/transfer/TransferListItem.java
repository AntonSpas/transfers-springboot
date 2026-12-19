package io.moneyflow.transfer.transfer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Элемент списка переводов: все поля {@link TransferResponse} плюс {@code direction}. Отдельный тип, чтобы ответ
 * {@code GET /transfers/{id}} остался прежним.
 */
public record TransferListItem(
        UUID id,
        UUID fromAccountId,
        UUID toAccountId,
        BigDecimal amount,
        BigDecimal fee,
        String currency,
        TransferStatus status,
        String failureReason,
        Instant createdAt,
        Instant updatedAt,
        Instant reversedAt,
        TransferDirection direction
) {

    public static TransferListItem from(Transfer transfer, TransferDirection direction) {
        TransferResponse r = TransferResponse.from(transfer);
        return new TransferListItem(r.id(), r.fromAccountId(), r.toAccountId(), r.amount(), r.fee(), r.currency(),
                r.status(), r.failureReason(), r.createdAt(), r.updatedAt(), r.reversedAt(), direction);
    }
}
