package io.moneyflow.assistant.client;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Элемент ответа notification-service: состояние доставки одного уведомления. */
public record NotificationDiagnostics(
        UUID id,
        String type,
        String status,
        int attempts,
        Instant nextAttemptAt,
        Instant sentAt,
        Instant sendingUntil,
        String lastError,
        Instant createdAt
) {

    public NotificationDiagnostics {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
    }
}
