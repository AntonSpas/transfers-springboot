package io.moneyflow.account.cache;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.moneyflow.account.account.Account;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Кэш ответа GET /accounts/{id}/balance в Redis (хэш: owner, currency, balance, version).
 *
 * <p>Правила:
 * <ul>
 *   <li>Любая запись проходит только если её {@code version} строго новее сохранённой (Lua-скрипт, атомарно).
 *       Поэтому читатель, получивший старое значение из базы, не затрёт значение, записанное после коммита.</li>
 *   <li>После коммита пополнения и перевода записывается новое значение (не удаление: удаление оставляет гонку).</li>
 *   <li>Сбой Redis никогда не доходит до вызывающего: он считается в метрике и пишется в лог (не чаще раза в 30 с).
 *       Чтение при сбое — промах (ответ берётся из базы), запись при сбое пропускается.</li>
 *   <li>Предел устаревания — TTL: если Redis был недоступен в момент записи после коммита, старое значение
 *       доживёт в кэше до конца срока жизни записи.</li>
 * </ul>
 */
@Component
public class BalanceCache {

    private static final Logger log = LoggerFactory.getLogger(BalanceCache.class);

    static final String KEY_PREFIX = "account:balance:v1:";
    static final String REQUESTS_METRIC = "balance.cache.requests";
    static final String WRITES_METRIC = "balance.cache.writes";
    private static final long LOG_INTERVAL_MILLIS = 30_000;

    /**
     * Возвращает 1, если значение записано, и 0, если сохранённая версия не старее. Версии — небольшие целые:
     * числа Lua (double) точны до 2^53, чего счётчику версий счёта хватает с большим запасом.
     */
    private static final DefaultRedisScript<Long> PUT_IF_NEWER = new DefaultRedisScript<>("""
            local current = tonumber(redis.call('HGET', KEYS[1], 'version'))
            if current and current >= tonumber(ARGV[1]) then
              return 0
            end
            redis.call('HSET', KEYS[1], 'owner', ARGV[2], 'currency', ARGV[3], 'balance', ARGV[4], 'version', ARGV[1])
            redis.call('PEXPIRE', KEYS[1], ARGV[5])
            return 1
            """, Long.class);

    /** Итог записи в кэш. */
    public enum WriteResult { STORED, STALE, ERROR }

    /** Итог чтения: попадание (значение есть), промах или ошибка Redis (значения нет, Redis, вероятно, недоступен). */
    public record Lookup(Status status, CachedBalance value) {
        public enum Status { HIT, MISS, ERROR }

        static Lookup hit(CachedBalance value) {
            return new Lookup(Status.HIT, value);
        }

        static Lookup miss() {
            return new Lookup(Status.MISS, null);
        }

        static Lookup error() {
            return new Lookup(Status.ERROR, null);
        }
    }

    private final StringRedisTemplate redis;
    private final BalanceCacheProperties properties;
    private final Clock clock;
    private final Counter hits;
    private final Counter misses;
    private final Counter readErrors;
    private final Counter stored;
    private final Counter stale;
    private final Counter writeErrors;
    private final AtomicLong lastLogMillis = new AtomicLong(Long.MIN_VALUE);

    public BalanceCache(StringRedisTemplate redis, BalanceCacheProperties properties, Clock clock,
                        MeterRegistry meters) {
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
        this.hits = requests(meters, "hit");
        this.misses = requests(meters, "miss");
        this.readErrors = requests(meters, "error");
        this.stored = writes(meters, "stored");
        this.stale = writes(meters, "stale");
        this.writeErrors = writes(meters, "error");
    }

    private static Counter requests(MeterRegistry meters, String result) {
        return Counter.builder(REQUESTS_METRIC)
                .description("Чтения баланса через кэш: hit, miss или error (Redis не ответил, ответ взят из базы)")
                .tag("result", result).register(meters);
    }

    private static Counter writes(MeterRegistry meters, String result) {
        return Counter.builder(WRITES_METRIC)
                .description("Записи в кэш баланса: stored, stale (версия не новее сохранённой) или error")
                .tag("result", result).register(meters);
    }

    public boolean enabled() {
        return properties.enabled();
    }

    /**
     * Значение из кэша. Ошибка Redis не пробрасывается: она считается в метрике, а результат — {@code ERROR}.
     * Повреждённая запись (нет поля, неверный формат) тоже считается ошибкой, но Redis при этом исправен:
     * запись удаляется, результат — {@code MISS}, и читатель заполнит кэш значением из базы.
     */
    public Lookup find(UUID accountId) {
        Map<Object, Object> entry;
        try {
            entry = redis.opsForHash().entries(key(accountId));
        } catch (RuntimeException e) {
            readErrors.increment();
            logFailure("чтение", e);
            return Lookup.error();
        }
        if (entry.isEmpty()) {
            misses.increment();
            return Lookup.miss();
        }
        CachedBalance value;
        try {
            value = new CachedBalance(
                    UUID.fromString((String) entry.get("owner")),
                    (String) entry.get("currency"),
                    new BigDecimal((String) entry.get("balance")),
                    Long.parseLong((String) entry.get("version")));
        } catch (RuntimeException e) {
            readErrors.increment();
            logFailure("разбор записи", e);
            evict(accountId);
            return Lookup.miss();
        }
        hits.increment();
        return Lookup.hit(value);
    }

    /** Удаляет запись, которую нельзя разобрать: иначе она осталась бы до конца TTL, а версия могла бы блокировать перезапись. */
    private void evict(UUID accountId) {
        try {
            redis.delete(key(accountId));
        } catch (RuntimeException e) {
            logFailure("удаление повреждённой записи", e);
        }
    }

    /** Записывает значение, если его версия новее сохранённой. Ошибки Redis не пробрасываются. */
    public WriteResult putIfNewer(UUID accountId, UUID ownerId, String currency, BigDecimal balance, long version) {
        try {
            Long result = redis.execute(PUT_IF_NEWER, List.of(key(accountId)),
                    Long.toString(version), ownerId.toString(), currency, balance.toPlainString(),
                    Long.toString(properties.ttl().toMillis()));
            if (result != null && result == 1L) {
                stored.increment();
                return WriteResult.STORED;
            }
            stale.increment();
            return WriteResult.STALE;
        } catch (RuntimeException e) {
            writeErrors.increment();
            logFailure("запись", e);
            return WriteResult.ERROR;
        }
    }

    public WriteResult putIfNewer(Account account) {
        return putIfNewer(account.getId(), account.getOwnerId(), account.getCurrency(),
                account.getBalance(), account.getVersion());
    }

    /**
     * Записывает новые значения счетов после коммита текущей транзакции; при откате ничего не пишется.
     * Версия и баланс читаются из сущности уже в afterCommit: к этому моменту Hibernate сбросил изменения
     * и увеличил {@code version}. При первой же ошибке Redis остальные счета пропускаются: каждая попытка при
     * недоступном Redis стоит до таймаута, а до конца транзакции соединение с базой ещё занято.
     * Пропущенное значение доживёт до конца TTL.
     */
    public void storeAfterCommit(Account... accounts) {
        if (!properties.enabled()) {
            return;
        }
        Runnable action = () -> {
            try {
                for (Account account : accounts) {
                    if (putIfNewer(account) == WriteResult.ERROR) {
                        break;
                    }
                }
            } catch (RuntimeException e) {
                // после коммита ошибка не должна дойти до клиента: деньги уже записаны
                logFailure("запись после коммита", e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    static String key(UUID accountId) {
        return KEY_PREFIX + accountId;
    }

    /** При длительном сбое лог не должен превращаться в поток: одна запись не чаще раза в 30 секунд. */
    private void logFailure(String operation, RuntimeException e) {
        long now = clock.millis();
        long last = lastLogMillis.get();
        if ((last == Long.MIN_VALUE || now - last >= LOG_INTERVAL_MILLIS)
                && lastLogMillis.compareAndSet(last, now)) {
            log.warn("Кэш баланса: ошибка Redis при операции «{}», работа продолжается без кэша: {}",
                    operation, e.toString());
        }
    }
}
