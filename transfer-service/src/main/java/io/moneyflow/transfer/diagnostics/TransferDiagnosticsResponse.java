package io.moneyflow.transfer.diagnostics;

import io.moneyflow.transfer.outbox.OutboxEvent;
import io.moneyflow.transfer.transfer.Transfer;
import io.moneyflow.transfer.transfer.TransferStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Состояние перевода и его событий для диагностики. Ключа идемпотентности, id пользователей и payload событий
 * здесь нет намеренно.
 */
public record TransferDiagnosticsResponse(
        UUID id,
        TransferStatus status,
        String failureReason,
        BigDecimal amount,
        BigDecimal fee,
        String currency,
        UUID fromAccountId,
        UUID toAccountId,
        Instant createdAt,
        Instant updatedAt,
        Instant reversedAt,
        int retryAttempts,
        Instant lastAttemptAt,
        Instant retryExhaustedAt,
        List<Event> events
) {

    /** Событие outbox. Отправленные удаляются по сроку хранения, поэтому список может быть пустым. */
    public record Event(
            UUID id,
            String type,
            Instant createdAt,
            Instant publishedAt,
            int attempts,
            Instant parkedAt,
            String lastError
    ) {

        static Event from(OutboxEvent event) {
            return new Event(event.getId(), event.getType(), event.getCreatedAt(), event.getPublishedAt(),
                    event.getAttempts(), event.getParkedAt(), event.getLastError());
        }
    }

    private static final int AMOUNT_SCALE = 4;

    static TransferDiagnosticsResponse from(Transfer transfer, List<OutboxEvent> events) {
        return new TransferDiagnosticsResponse(
                transfer.getId(),
                transfer.getStatus(),
                transfer.getFailureReason(),
                transfer.getAmount().setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY),
                transfer.getFee().setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY),
                transfer.getCurrency(),
                transfer.getFromAccountId(),
                transfer.getToAccountId(),
                transfer.getCreatedAt(),
                transfer.getUpdatedAt(),
                transfer.getReversedAt(),
                transfer.getRetryAttempts(),
                transfer.getLastAttemptAt(),
                transfer.getRetryExhaustedAt(),
                events.stream().map(Event::from).toList());
    }
}
