package io.moneyflow.account.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Сроки refresh-токенов. Неверное значение останавливает старт.
 *
 * @param ttl         срок одного токена; каждая ротация выдаёт новый токен с новым сроком
 * @param maxLifetime предельный срок всей цепочки от входа по паролю; ротация его не продлевает
 */
@ConfigurationProperties(prefix = "app.refresh-token")
public record RefreshTokenProperties(@DefaultValue("7d") Duration ttl,
                                     @DefaultValue("30d") Duration maxLifetime) {

    public RefreshTokenProperties {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("app.refresh-token.ttl должен быть положительным, получено: " + ttl);
        }
        if (maxLifetime == null || maxLifetime.compareTo(ttl) < 0) {
            throw new IllegalArgumentException(
                    "app.refresh-token.max-lifetime должен быть не меньше ttl (" + ttl + "), получено: " + maxLifetime);
        }
    }
}
