package io.moneyflow.assistant.client;

import org.springframework.core.ParameterizedTypeReference;

import java.util.List;
import java.util.UUID;

/** Уведомления по событию из notification-service (от нуля до двух). */
public class NotificationDiagnosticsClient {

    private final DiagnosticsHttp http;

    NotificationDiagnosticsClient(DiagnosticsHttp http) {
        this.http = http;
    }

    /**
     * @return пустой список, если уведомлений нет; успешный перевод даёт два (получателю и отправителю)
     * @throws DiagnosticsException если данные получить не удалось
     */
    public List<NotificationDiagnostics> findBySourceEvent(UUID sourceEventId) {
        return http.get(new ParameterizedTypeReference<>() {
        }, "/internal/diagnostics/notifications?sourceEventId={id}", sourceEventId);
    }
}
