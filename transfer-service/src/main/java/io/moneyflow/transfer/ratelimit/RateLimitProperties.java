package io.moneyflow.transfer.ratelimit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Ограничение частоты запросов. Число — предложение, а не результат измерений; переопределяется переменными
 * окружения (см. application.yml). Неверное значение останавливает старт.
 *
 * @param enabled {@code false} отключает все правила целиком: Redis при этом не вызывается
 * @param transfer создание перевода: считается на пользователя (sub токена)
 */
@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(@DefaultValue("true") boolean enabled, Rule transfer) {

    public RateLimitProperties {
        transfer = transfer != null ? transfer : new Rule(30, Duration.ofMinutes(1));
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
