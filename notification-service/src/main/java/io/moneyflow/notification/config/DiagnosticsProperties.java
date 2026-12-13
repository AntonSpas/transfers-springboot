package io.moneyflow.notification.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Секрет диагностики {@code /internal/diagnostics/**} (заголовок {@code X-Diagnostics-Token}, переменная
 * {@code DIAGNOSTICS_API_TOKEN}). Отдельный от {@code INTERNAL_API_TOKEN}: тот двигает деньги, а этот только читает.
 * Пустое значение останавливает старт.
 */
@ConfigurationProperties(prefix = "app.diagnostics")
public record DiagnosticsProperties(String apiToken) {

    public DiagnosticsProperties {
        if (apiToken == null || apiToken.isBlank()) {
            throw new IllegalArgumentException("DIAGNOSTICS_API_TOKEN не должен быть пустым: это секрет "
                    + "для запросов /internal/diagnostics/**");
        }
    }

    /** Секрет не выводится. */
    @Override
    public String toString() {
        return "DiagnosticsProperties[apiToken=***]";
    }
}
