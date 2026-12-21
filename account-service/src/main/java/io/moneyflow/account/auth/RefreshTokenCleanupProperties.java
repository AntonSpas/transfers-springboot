package io.moneyflow.account.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Очистка refresh-токенов. Удаляются токены семейств, у которых вышел предельный срок: раньше семейство целиком
 * не удаляется, чтобы повтор старого использованного токена по-прежнему отзывал цепочку. Неверное значение
 * останавливает старт.
 *
 * @param enabled   включён ли периодический запуск (сам компонент существует всегда)
 * @param interval  пауза между проходами (от конца предыдущего)
 * @param batchSize сколько строк удаляется одной транзакцией
 */
@ConfigurationProperties(prefix = "app.refresh-token.cleanup")
public record RefreshTokenCleanupProperties(@DefaultValue("true") boolean enabled,
                                            @DefaultValue("1h") Duration interval,
                                            @DefaultValue("1000") int batchSize) {

    public RefreshTokenCleanupProperties {
        if (interval == null || interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException(
                    "app.refresh-token.cleanup.interval должен быть положительным, получено: " + interval);
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException(
                    "app.refresh-token.cleanup.batch-size должен быть не меньше 1, получено: " + batchSize);
        }
    }
}
