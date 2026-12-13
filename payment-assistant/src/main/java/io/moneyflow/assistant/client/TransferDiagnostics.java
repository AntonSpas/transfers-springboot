package io.moneyflow.assistant.client;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Ответ transfer-service. Статус и тип события — строки: новое значение в ядре не должно ломать разбор.
 * Ответ без обязательных полей считается непонятным.
 */
public record TransferDiagnostics(
        UUID id,
        String status,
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

    public TransferDiagnostics {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(fee, "fee");
        events = List.copyOf(events);
    }

    public record Event(
            UUID id,
            String type,
            Instant createdAt,
            Instant publishedAt,
            int attempts,
            Instant parkedAt,
            String lastError
    ) {

        public Event {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(type, "type");
        }
    }
}
