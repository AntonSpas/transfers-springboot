package io.moneyflow.account.auth;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Удаляет refresh-токены семейств, у которых вышел предельный срок. Проход {@link #runOnce()} удаляет всё накопившееся
 * партиями, каждая в своей короткой транзакции (как {@code OutboxCleaner} в transfer-service).
 */
@Service
public class RefreshTokenCleaner {

    static final String CLEANED_METRIC = "refresh_tokens.cleaned";

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenCleaner.class);

    private final RefreshTokenRepository repository;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final RefreshTokenCleanupProperties properties;
    private final Counter cleanedCounter;

    public RefreshTokenCleaner(RefreshTokenRepository repository, PlatformTransactionManager transactionManager,
                               Clock clock, RefreshTokenCleanupProperties properties, MeterRegistry meterRegistry) {
        this.repository = repository;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.properties = properties;
        this.cleanedCounter = Counter.builder(CLEANED_METRIC)
                .description("Удалённые просроченные refresh-токены")
                .register(meterRegistry);
    }

    /** @return сколько строк удалено за проход */
    public int runOnce() {
        Instant cutoff = clock.instant().truncatedTo(ChronoUnit.MICROS);
        int total = 0;
        int deleted;
        do {
            deleted = tx.execute(status -> repository.deleteExpiredFamilies(cutoff, properties.batchSize()));
            cleanedCounter.increment(deleted);
            total += deleted;
        } while (deleted == properties.batchSize() && !Thread.currentThread().isInterrupted());
        if (total > 0) {
            log.info("Refresh token cleanup: deleted {} tokens of families expired before {}", total, cutoff);
        }
        return total;
    }
}
