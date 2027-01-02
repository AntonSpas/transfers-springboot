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
        String senderName,
        String recipientName,
        Instant reversibleUntil,
        TransferDirection direction
) {

    /**
     * Элемент для пользователя в роли {@code direction}. Получателю (INCOMING) отправитель виден только счётом
     * списания и суммой: комиссию платит отправитель сверх суммы (получатель получает {@code amount} целиком),
     * поэтому {@code fee} ему не показывается ({@code null}); {@code failureReason} тоже скрыт (входящих отказов
     * не бывает). Владельца отправителя и ключа идемпотентности в ответе нет ни в какой роли.
     */
    public static TransferListItem from(Transfer transfer, TransferDirection direction) {
        TransferResponse r = TransferResponse.from(transfer);
        boolean incoming = direction == TransferDirection.INCOMING;
        return new TransferListItem(r.id(), r.fromAccountId(), r.toAccountId(), r.amount(),
                incoming ? null : r.fee(), r.currency(), r.status(), incoming ? null : r.failureReason(),
                r.createdAt(), r.updatedAt(), r.reversedAt(), r.senderName(), r.recipientName(),
                incoming ? null : r.reversibleUntil(), direction);
    }

    // имена не должны попадать в логи
    @Override
    public String toString() {
        return "TransferListItem[id=" + id + ", status=" + status + ", direction=" + direction + "]";
    }
}
