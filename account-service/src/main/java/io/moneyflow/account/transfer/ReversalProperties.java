package io.moneyflow.account.transfer;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.time.Instant;

/**
 * Настройки возврата. Неверное значение останавливает старт.
 *
 * @param window сколько после перевода его ещё можно вернуть (по умолчанию 24 часа)
 */
@ConfigurationProperties(prefix = "app.reversal")
public record ReversalProperties(@DefaultValue("24h") Duration window) {

    public ReversalProperties {
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("app.reversal.window должен быть положительным, получено: " + window);
        }
    }

    /** До какого момента включительно можно вернуть перевод, списанный в {@code debitedAt}. */
    public Instant deadline(Instant debitedAt) {
        return debitedAt.plus(window);
    }
}
