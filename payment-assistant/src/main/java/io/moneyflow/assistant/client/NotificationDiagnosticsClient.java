package io.moneyflow.assistant.client;

import org.springframework.core.ParameterizedTypeReference;

import java.util.List;
import java.util.UUID;

/** Уведомление по событию из notification-service. */
public class NotificationDiagnosticsClient {

    private final DiagnosticsHttp http;

    NotificationDiagnosticsClient(DiagnosticsHttp http) {
        this.http = http;
    }

    /**
     * @return пустой список, если уведомления нет
     * @throws DiagnosticsException если данные получить не удалось
     */
    public List<NotificationDiagnostics> findBySourceEvent(UUID sourceEventId) {
        return http.get(new ParameterizedTypeReference<>() {
        }, "/internal/diagnostics/notifications?sourceEventId={id}", sourceEventId);
    }
}
