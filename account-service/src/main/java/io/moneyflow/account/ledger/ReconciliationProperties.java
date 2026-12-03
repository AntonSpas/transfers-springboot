package io.moneyflow.account.ledger;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Настройки сверки ledger. Неверные значения останавливают старт с понятным сообщением,
 * даже если сверка выключена: так ошибка в конфигурации не прячется до момента включения.
 *
 * @param enabled  включён ли периодический запуск (сам компонент и метрики существуют всегда)
 * @param interval пауза между проходами (от конца предыдущего)
 */
@ConfigurationProperties(prefix = "app.ledger.reconciliation")
public record ReconciliationProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("5m") Duration interval
) {

    public ReconciliationProperties {
        if (interval == null || interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException(
                    "app.ledger.reconciliation.interval должен быть положительным, получено: " + interval);
        }
    }
}
