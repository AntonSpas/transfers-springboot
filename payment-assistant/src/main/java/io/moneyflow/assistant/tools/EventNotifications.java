package io.moneyflow.assistant.tools;

import io.moneyflow.assistant.client.NotificationDiagnostics;

import java.util.List;
import java.util.UUID;

/** Уведомления по событию (до двух). Голый {@code []} модели ничего не говорит, поэтому рядом лежит, о каком событии речь. */
public record EventNotifications(UUID sourceEventId, List<NotificationDiagnostics> notifications) {

    public EventNotifications {
        notifications = List.copyOf(notifications);
    }
}
