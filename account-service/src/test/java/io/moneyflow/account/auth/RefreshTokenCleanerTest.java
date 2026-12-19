package io.moneyflow.account.auth;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Очистка: удаляются токены семейств с вышедшим предельным сроком, остальные остаются. */
class RefreshTokenCleanerTest extends IntegrationTestBase {

    private static final Duration TTL = Duration.ofDays(7);
    private static final Duration MAX_LIFETIME = Duration.ofDays(30);

    @Autowired
    private RefreshTokenRepository tokens;
    @Autowired
    private PlatformTransactionManager txManager;
    @Autowired
    private AuditService audit;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private RefreshTokenService serviceAt(Instant now) {
        return new RefreshTokenService(tokens, new RefreshTokenProperties(TTL, MAX_LIFETIME),
                Clock.fixed(now, ZoneOffset.UTC), audit);
    }

    private String issueAt(UUID user, Instant now) {
        return new TransactionTemplate(txManager).execute(status -> serviceAt(now).issue(user)).value();
    }

    private RefreshTokenCleaner cleaner(int batchSize) {
        return new RefreshTokenCleaner(tokens, txManager, Clock.systemUTC(),
                new RefreshTokenCleanupProperties(true, Duration.ofHours(1), batchSize), meters);
    }

    private int countFor(UUID user) {
        return jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ?", Integer.class, user);
    }

    @Test
    void deletesOnlyFamiliesPastTheirMaxLifetime() {
        UUID user = newUser();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        issueAt(user, now.minus(Duration.ofDays(31)));
        issueAt(user, now.minus(Duration.ofDays(40)));
        // семейство ещё живо, хотя этот токен уже просрочен: его повтор должен отзывать цепочку
        String alive = issueAt(user, now.minus(Duration.ofDays(10)));

        int deleted = cleaner(100).runOnce();

        assertThat(deleted).isGreaterThanOrEqualTo(2);
        assertThat(countFor(user)).isEqualTo(1);
        assertThat(tokens.findByTokenHash(RefreshTokenService.hash(alive))).isPresent();
        assertThat(meters.get(RefreshTokenCleaner.CLEANED_METRIC).counter().count())
                .isEqualTo((double) deleted);
    }

    @Test
    void deletesInBatchesUntilNothingIsLeft() {
        UUID user = newUser();
        Instant old = Instant.now().minus(Duration.ofDays(60)).truncatedTo(ChronoUnit.MICROS);
        for (int i = 0; i < 5; i++) {
            issueAt(user, old);
        }

        cleaner(2).runOnce();

        assertThat(countFor(user)).isZero();
    }

    @Test
    void secondRunFindsNothingToDeleteForTheSameData() {
        UUID user = newUser();
        issueAt(user, Instant.now().minus(Duration.ofDays(60)).truncatedTo(ChronoUnit.MICROS));
        cleaner(100).runOnce();

        cleaner(100).runOnce();

        assertThat(countFor(user)).isZero();
    }

    @Test
    void deletesAWholeRotatedFamilyDespiteTheLinkBetweenTokens() {
        UUID user = newUser();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        // оба токена одного семейства уходят вместе, ссылка previous_id не мешает
        String first = issueAt(user, now.minus(Duration.ofDays(35)));
        new TransactionTemplate(txManager).execute(status ->
                serviceAt(now.minus(Duration.ofDays(33))).rotate(first));

        cleaner(100).runOnce();

        assertThat(countFor(user)).isZero();
    }
}
