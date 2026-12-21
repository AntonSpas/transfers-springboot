package io.moneyflow.transfer.ratelimit;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.moneyflow.transfer.ratelimit.RateLimitProperties.Rule;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Счётчики запросов в Redis: фиксированное окно, одна атомарная Lua-операция (INCR и PEXPIRE при первом запросе).
 *
 * <p>Правила:
 * <ul>
 *   <li>Ключ {@code ratelimit:v1:<правило>:<субъект>} всегда получает срок жизни, равный окну: Redis работает с
 *       политикой {@code noeviction} и лимитом памяти, ключ без срока там остался бы навсегда.</li>
 *   <li>Считаются все запросы, в том числе отклонённые; клиент, который не ждёт {@code Retry-After}, окно не продлевает
 *       (срок задаётся один раз, при первом запросе окна).</li>
 *   <li>Сбой Redis никогда не доходит до клиента (fail-open): запрос пропускается, сбой считается в метрике и пишется
 *       в лог не чаще раза в 30 с. Как и у кэша баланса.</li>
 *   <li>Субъект в ключе — адрес, id пользователя или хэш почты; почта в открытом виде в Redis не попадает.</li>
 * </ul>
 *
 * <p>Механизм тот же, что в account-service (задача 1.8); правило здесь одно: {@code transfer}.
 *
 * <p>Предел: фиксированное окно допускает до двойного лимита на стыке двух окон.
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    static final String KEY_PREFIX = "ratelimit:v1:";
    static final String REJECTED_METRIC = "rate_limit.rejected";
    static final String ERRORS_METRIC = "rate_limit.errors";
    private static final long LOG_INTERVAL_MILLIS = 30_000;

    /** Возвращает «счётчик:остаток окна в мс». PTTL < 0 (ключ без срока) чинится сразу: так счётчик не станет вечным. */
    private static final DefaultRedisScript<String> HIT = new DefaultRedisScript<>("""
            local n = redis.call('INCR', KEYS[1])
            local ttl = redis.call('PTTL', KEYS[1])
            if n == 1 or ttl < 0 then
              redis.call('PEXPIRE', KEYS[1], ARGV[1])
              ttl = tonumber(ARGV[1])
            end
            return n .. ':' .. ttl
            """, String.class);

    /** Итог проверки. {@code retryAfterSeconds} заполнено только при отказе. */
    public record Decision(boolean allowed, long retryAfterSeconds) {
        static final Decision ALLOWED = new Decision(true, 0);
    }

    private final StringRedisTemplate redis;
    private final RateLimitProperties properties;
    private final Clock clock;
    private final MeterRegistry meters;
    private final AtomicLong lastLogMillis = new AtomicLong(Long.MIN_VALUE);

    public RateLimiter(StringRedisTemplate redis, RateLimitProperties properties, Clock clock, MeterRegistry meters) {
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
        this.meters = meters;
    }

    /** Учитывает один запрос и сообщает, укладывается ли он в правило. */
    public Decision hit(String rule, String subject, Rule limits) {
        if (!properties.enabled()) {
            return Decision.ALLOWED;
        }
        try {
            String result = redis.execute(HIT, List.of(key(rule, subject)), Long.toString(limits.window().toMillis()));
            int colon = result == null ? -1 : result.indexOf(':');
            if (colon < 0) {
                throw new IllegalStateException("неожиданный ответ скрипта: " + result);
            }
            long count = Long.parseLong(result.substring(0, colon));
            if (count <= limits.limit()) {
                return Decision.ALLOWED;
            }
            long ttlMillis = Long.parseLong(result.substring(colon + 1));
            Counter.builder(REJECTED_METRIC)
                    .description("Запросы, отклонённые ограничением частоты, по правилам")
                    .tag("rule", rule).register(meters).increment();
            return new Decision(false, Math.max(1, (ttlMillis + 999) / 1000));
        } catch (RuntimeException e) {
            Counter.builder(ERRORS_METRIC)
                    .description("Сбои Redis при проверке ограничения частоты (запрос пропущен), по правилам")
                    .tag("rule", rule).register(meters).increment();
            logFailure(rule, e);
            return Decision.ALLOWED;
        }
    }

    /** Как {@link #hit}, но при отказе бросает {@link RateLimitExceededException} (429 с Retry-After). */
    public void require(String rule, String subject, Rule limits) {
        Decision decision = hit(rule, subject, limits);
        if (!decision.allowed()) {
            throw new RateLimitExceededException(decision.retryAfterSeconds());
        }
    }

    static String key(String rule, String subject) {
        return KEY_PREFIX + rule + ":" + subject;
    }

    /** Короткий стабильный отпечаток значения (например, почты) для ключа: 32 hex-символа SHA-256. */
    public static String fingerprint(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private void logFailure(String rule, RuntimeException e) {
        long now = clock.millis();
        long last = lastLogMillis.get();
        if ((last == Long.MIN_VALUE || now - last >= LOG_INTERVAL_MILLIS) && lastLogMillis.compareAndSet(last, now)) {
            log.warn("Ограничение частоты: ошибка Redis (правило {}), запросы пропускаются без проверки: {}",
                    rule, e.toString());
        }
    }
}
