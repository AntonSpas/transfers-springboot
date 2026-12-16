package io.moneyflow.assistant.client;

/**
 * Данные сервиса получить не удалось. В сообщении только сервис и причина: ни секрета, ни тела ответа в нём нет.
 */
public class DiagnosticsException extends RuntimeException {

    public enum Service {
        TRANSFER("transfer-service"),
        ACCOUNT("account-service"),
        NOTIFICATION("notification-service");

        private final String title;

        Service(String title) {
            this.title = title;
        }

        public String title() {
            return title;
        }
    }

    public enum Reason {
        /** Перевода не существует. Так отвечает только transfer-service. */
        NOT_FOUND,
        /** Сервис отклонил секрет: ошибка настройки, повтор не поможет. */
        UNAUTHORIZED,
        /** Нет соединения, таймаут, ошибка сервера или непонятный ответ. */
        UNAVAILABLE
    }

    private final Service service;
    private final Reason reason;

    DiagnosticsException(Service service, Reason reason, Throwable cause) {
        super(service.title() + ": " + reason, cause);
        this.service = service;
        this.reason = reason;
    }

    public Service service() {
        return service;
    }

    public Reason reason() {
        return reason;
    }
}
