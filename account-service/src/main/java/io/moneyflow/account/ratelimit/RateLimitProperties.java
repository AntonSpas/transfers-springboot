package io.moneyflow.account.ratelimit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Ограничение частоты запросов. Числа — предложение, а не результат измерений; переопределяются переменными
 * окружения (см. application.yml). Неверное значение останавливает старт.
 *
 * @param enabled {@code false} отключает все правила целиком: Redis при этом не вызывается
 */
@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(@DefaultValue("true") boolean enabled,
                                  Rule login, Rule register, Rule refresh, Rule lookup) {

    public RateLimitProperties {
        login = login != null ? login : new Rule(10, Duration.ofMinutes(15));
        register = register != null ? register : new Rule(10, Duration.ofHours(1));
        refresh = refresh != null ? refresh : new Rule(30, Duration.ofMinutes(1));
        lookup = lookup != null ? lookup : new Rule(20, Duration.ofMinutes(10));
    }

    public static RateLimitProperties defaults() {
        return new RateLimitProperties(true, null, null, null, null);
    }

    /**
     * Одно правило: не больше {@code limit} запросов за {@code window}. Окно фиксированное: счётчик живёт
     * от первого запроса и исчезает по истечении окна.
     */
    public record Rule(int limit, Duration window) {

        public Rule {
            if (limit < 1) {
                throw new IllegalArgumentException("app.rate-limit: limit должен быть не меньше 1, получено: " + limit);
            }
            if (window == null || window.compareTo(Duration.ofSeconds(1)) < 0) {
                throw new IllegalArgumentException("app.rate-limit: window должен быть не меньше 1 секунды, получено: " + window);
            }
        }
    }
}
