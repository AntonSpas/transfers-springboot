package io.moneyflow.assistant.client;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Секрет диагностики трёх сервисов (заголовок X-Diagnostics-Token, переменная DIAGNOSTICS_API_TOKEN).
 * Других секретов ассистент не получает, поэтому менять данные он не может. Пустое значение останавливает старт.
 */
@ConfigurationProperties(prefix = "app.diagnostics")
public record DiagnosticsProperties(String apiToken) {

    public DiagnosticsProperties {
        if (apiToken == null || apiToken.isBlank()) {
            throw new IllegalArgumentException("DIAGNOSTICS_API_TOKEN не должен быть пустым");
        }
    }

    /** Секрет не выводится. */
    @Override
    public String toString() {
        return "DiagnosticsProperties[apiToken=***]";
    }
}
