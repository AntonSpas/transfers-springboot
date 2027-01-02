package io.moneyflow.transfer.transfer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/**
 * Ответ API по переводу. Сущность наружу не отдаётся. {@code id} это {@code transferId}.
 * {@code amount} — сумма, которую получит получатель; {@code fee} — комиссия, которую отправитель платит сверх неё
 * (0, пока перевод не завершён, при отказе и у переводов без комиссии). Со счёта отправителя списывается
 * {@code amount + fee}. {@code reversedAt} заполнено только у возвращённого перевода (статус REVERSED).
 * {@code senderName} и {@code recipientName} это сокращённые имена («Анна П.») или {@code null}.
 * {@code reversibleUntil} заполнено только у COMPLETED: до какого момента перевод можно вернуть. Окончательное
 * решение принимает account-service в момент возврата.
 */
public record TransferResponse(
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
        String senderName,
        String recipientName,
        Instant reversibleUntil
) {

    private static final int AMOUNT_SCALE = 4;

    // имена не должны попадать в логи
    @Override
    public String toString() {
        return "TransferResponse[id=" + id + ", status=" + status + "]";
    }

    public static TransferResponse from(Transfer transfer) {
        return new TransferResponse(
                transfer.getId(),
                transfer.getFromAccountId(),
                transfer.getToAccountId(),
                // одинаковый вид суммы (10.5000) и в ответе на создание, и при последующем чтении из БД
                transfer.getAmount().setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY),
                transfer.getFee().setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY),
                transfer.getCurrency(),
                transfer.getStatus(),
                transfer.getFailureReason(),
                transfer.getCreatedAt(),
                transfer.getUpdatedAt(),
                transfer.getReversedAt(),
                transfer.getFromOwnerName(),
                transfer.getToOwnerName(),
                transfer.getStatus() == TransferStatus.COMPLETED ? transfer.getReversibleUntil() : null);
    }
}
