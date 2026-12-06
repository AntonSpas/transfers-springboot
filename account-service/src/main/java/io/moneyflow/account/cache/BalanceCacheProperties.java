package io.moneyflow.account.cache;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Настройки кэша баланса. Неверные значения останавливают старт с понятным сообщением,
 * даже если кэш выключен: так ошибка в конфигурации не прячется до момента включения.
 *
 * @param enabled включён ли кэш (выключенный не обращается к Redis вообще)
 * @param ttl     срок жизни записи; он же предел устаревания, если Redis был недоступен в момент записи после коммита
 */
@ConfigurationProperties(prefix = "app.balance-cache")
public record BalanceCacheProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("30s") Duration ttl
) {

    public BalanceCacheProperties {
        if (ttl == null || ttl.toMillis() < 1) {
            throw new IllegalArgumentException(
                    "app.balance-cache.ttl должен быть не меньше 1 мс, получено: " + ttl);
        }
    }
}
