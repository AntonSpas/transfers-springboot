package io.moneyflow.assistant.client;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;

/** Адреса сервисов ядра и таймауты запросов к ним. Неверные значения останавливают старт. */
@ConfigurationProperties(prefix = "app.services")
public record ServicesProperties(
        URI transferUrl,
        URI accountUrl,
        URI notificationUrl,
        Duration connectTimeout,
        Duration readTimeout
) {

    public ServicesProperties {
        requireHttpUrl("transfer-url", transferUrl);
        requireHttpUrl("account-url", accountUrl);
        requireHttpUrl("notification-url", notificationUrl);
        requirePositive("connect-timeout", connectTimeout);
        requirePositive("read-timeout", readTimeout);
    }

    private static void requireHttpUrl(String name, URI url) {
        if (url == null || url.getHost() == null
                || !("http".equals(url.getScheme()) || "https".equals(url.getScheme()))) {
            throw new IllegalArgumentException("app.services." + name + " должен быть адресом http(s)");
        }
    }

    private static void requirePositive(String name, Duration value) {
        if (value == null || !value.isPositive()) {
            throw new IllegalArgumentException("app.services." + name + " должен быть больше нуля");
        }
    }
}
