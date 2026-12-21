package io.moneyflow.notification.notification;

import java.time.Instant;
import java.util.UUID;

/**
 * Уведомление в публичном API. Только то, что нужно показать пользователю. Состояние доставки (status, attempts,
 * lastError), id пользователя и id события наружу не уходят: это внутренняя кухня.
 */
public record NotificationResponse(UUID id, NotificationType type, String message, Instant createdAt) {

    static NotificationResponse from(Notification notification) {
        return new NotificationResponse(notification.getId(), notification.getType(), notification.getMessage(),
                notification.getCreatedAt());
    }
}
