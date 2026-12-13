package io.moneyflow.notification.diagnostics;

import io.moneyflow.notification.notification.Notification;
import io.moneyflow.notification.notification.NotificationStatus;
import io.moneyflow.notification.notification.NotificationType;

import java.time.Instant;
import java.util.UUID;

/** Состояние доставки уведомления. Текста уведомления и id пользователя здесь нет намеренно. */
public record NotificationDiagnosticsResponse(
        UUID id,
        NotificationType type,
        NotificationStatus status,
        int attempts,
        Instant nextAttemptAt,
        Instant sentAt,
        Instant sendingUntil,
        String lastError,
        Instant createdAt
) {

    static NotificationDiagnosticsResponse from(Notification notification) {
        return new NotificationDiagnosticsResponse(notification.getId(), notification.getType(),
                notification.getStatus(), notification.getAttempts(), notification.getNextAttemptAt(),
                notification.getSentAt(), notification.getSendingUntil(), notification.getLastError(),
                notification.getCreatedAt());
    }
}
