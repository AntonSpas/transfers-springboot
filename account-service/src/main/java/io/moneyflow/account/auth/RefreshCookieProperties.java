package io.moneyflow.account.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Настройки cookie с refresh-токеном.
 *
 * @param secure флаг {@code Secure}: cookie уходит только по HTTPS. По умолчанию выключен, чтобы работало
 *               на http://localhost; за HTTPS-прокси его нужно включать (APP_REFRESH_TOKEN_COOKIE_SECURE=true)
 */
@ConfigurationProperties(prefix = "app.refresh-token.cookie")
public record RefreshCookieProperties(@DefaultValue("false") boolean secure) {
}
