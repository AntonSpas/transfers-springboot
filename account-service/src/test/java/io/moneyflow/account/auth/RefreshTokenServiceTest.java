package io.moneyflow.account.auth;

import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.auth.RotationResult.Reason;
import io.moneyflow.account.auth.RotationResult.Rejected;
import io.moneyflow.account.auth.RotationResult.Rotated;
import io.moneyflow.account.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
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

/**
 * Выдача и ротация на настоящей базе. Для проверки сроков сервис собирается вручную с {@link Clock},
 * стоящим в нужном моменте, транзакцию открывает {@link TransactionTemplate}: второй контекст не нужен.
 */
class RefreshTokenServiceTest extends IntegrationTestBase {

    private static final Duration TTL = Duration.ofDays(7);
    private static final Duration MAX_LIFETIME = Duration.ofDays(30);
    private static final Instant LOGIN = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Autowired
    private RefreshTokenRepository tokens;
    @Autowired
    private RefreshTokenService wiredService;
    @Autowired
    private PlatformTransactionManager txManager;
    @Autowired
    private AuditService audit;

    private RefreshTokenService at(Instant now) {
        return new RefreshTokenService(tokens, new RefreshTokenProperties(TTL, MAX_LIFETIME),
                Clock.fixed(now, ZoneOffset.UTC), audit);
    }

    private IssuedRefreshToken issue(UUID user, Instant now) {
        return new TransactionTemplate(txManager).execute(status -> at(now).issue(user));
    }

    private RotationResult rotate(String raw, Instant now) {
        return new TransactionTemplate(txManager).execute(status -> at(now).rotate(raw));
    }

    private IssuedRefreshToken rotated(String raw, Instant now) {
        RotationResult result = rotate(raw, now);
        assertThat(result).isInstanceOf(Rotated.class);
        return ((Rotated) result).token();
    }

    private RefreshToken stored(String raw) {
        return tokens.findByTokenHash(RefreshTokenService.hash(raw)).orElseThrow();
    }

    private int countFor(UUID user) {
        return jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ?", Integer.class, user);
    }

    // ------------------------------------------------------------------ выдача

    @Test
    void issuedTokenStartsNewFamily() {
        UUID user = newUser();

        IssuedRefreshToken issued = issue(user, LOGIN);

        assertThat(issued.value()).matches("[A-Za-z0-9_-]{43}");
        assertThat(issued.expiresAt()).isEqualTo(LOGIN.plus(TTL));
        RefreshToken row = stored(issued.value());
        assertThat(row.getUserId()).isEqualTo(user);
        assertThat(row.getPreviousId()).isNull();
        assertThat(row.getUsedAt()).isNull();
        assertThat(row.getRevokedAt()).isNull();
        assertThat(row.getCreatedAt()).isEqualTo(LOGIN);
        assertThat(row.getExpiresAt()).isEqualTo(LOGIN.plus(TTL));
        assertThat(row.getFamilyExpiresAt()).isEqualTo(LOGIN.plus(MAX_LIFETIME));
    }

    @Test
    void onlyTheHashIsStored() {
        UUID user = newUser();

        String raw = issue(user, LOGIN).value();

        String row = jdbc.queryForObject("select t::text from refresh_tokens t where user_id = ?", String.class, user);
        assertThat(row).contains(RefreshTokenService.hash(raw)).doesNotContain(raw);
    }

    @Test
    void everyLoginGetsItsOwnTokenAndFamily() {
        UUID user = newUser();

        String first = issue(user, LOGIN).value();
        String second = issue(user, LOGIN).value();

        assertThat(second).isNotEqualTo(first);
        assertThat(stored(second).getFamilyId()).isNotEqualTo(stored(first).getFamilyId());
    }

    @Test
    void tokenValueIsNotPrinted() {
        IssuedRefreshToken issued = issue(newUser(), LOGIN);

        assertThat(issued.toString()).doesNotContain(issued.value()).contains("redacted");
        assertThat(new Rotated(UUID.randomUUID(), issued).toString()).doesNotContain(issued.value());
    }

    // ------------------------------------------------------------------ ротация

    @Test
    void rotationMarksOldTokenUsedAndIssuesNextInTheSameFamily() {
        UUID user = newUser();
        String first = issue(user, LOGIN).value();
        Instant later = LOGIN.plus(Duration.ofHours(1));

        RotationResult result = rotate(first, later);

        assertThat(result).isInstanceOf(Rotated.class);
        Rotated rotated = (Rotated) result;
        assertThat(rotated.userId()).isEqualTo(user);
        String second = rotated.token().value();
        assertThat(second).isNotEqualTo(first);
        RefreshToken old = stored(first);
        RefreshToken next = stored(second);
        assertThat(old.getUsedAt()).isEqualTo(later);
        assertThat(next.getUsedAt()).isNull();
        assertThat(next.getFamilyId()).isEqualTo(old.getFamilyId());
        assertThat(next.getPreviousId()).isEqualTo(old.getId());
        assertThat(next.getExpiresAt()).isEqualTo(later.plus(TTL));
        assertThat(next.getFamilyExpiresAt()).isEqualTo(old.getFamilyExpiresAt());
    }

    @Test
    void usedTokenIsRejectedAndNothingIsIssued() {
        UUID user = newUser();
        String first = issue(user, LOGIN).value();
        rotated(first, LOGIN.plusSeconds(1));

        assertThat(rotate(first, LOGIN.plusSeconds(2))).isEqualTo(new Rejected(Reason.USED));
        assertThat(countFor(user)).isEqualTo(2);
    }

    @Test
    void usedTokenIsReportedAsUsedEvenAfterItExpired() {
        String first = issue(newUser(), LOGIN).value();
        rotated(first, LOGIN.plusSeconds(1));

        assertThat(rotate(first, LOGIN.plus(TTL).plusSeconds(1))).isEqualTo(new Rejected(Reason.USED));
    }

    @Test
    void revokedTokenIsRejected() {
        UUID user = newUser();
        String raw = issue(user, LOGIN).value();
        jdbc.update("update refresh_tokens set revoked_at = now() where user_id = ?", user);

        assertThat(rotate(raw, LOGIN.plusSeconds(1))).isEqualTo(new Rejected(Reason.REVOKED));
        assertThat(countFor(user)).isEqualTo(1);
    }

    @Test
    void wellFormedButUnknownTokenIsRejected() {
        assertThat(rotate("A".repeat(43), LOGIN)).isEqualTo(new Rejected(Reason.UNKNOWN));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"short", "with spaces and symbols !!!", "   "})
    void malformedTokenIsRejected(String raw) {
        assertThat(rotate(raw, LOGIN)).isEqualTo(new Rejected(Reason.UNKNOWN));
    }

    // ------------------------------------------------------------------ сроки

    @Test
    void tokenWorksJustBeforeItExpires() {
        String raw = issue(newUser(), LOGIN).value();

        rotated(raw, LOGIN.plus(TTL).minusSeconds(1));
    }

    @Test
    void tokenIsRejectedAtTheMomentItExpires() {
        UUID user = newUser();
        String raw = issue(user, LOGIN).value();

        assertThat(rotate(raw, LOGIN.plus(TTL))).isEqualTo(new Rejected(Reason.EXPIRED));
        assertThat(stored(raw).getUsedAt()).isNull();
        assertThat(countFor(user)).isEqualTo(1);
    }

    @Test
    void rotationDoesNotExtendTheFamilyBeyondMaxLifetime() {
        String raw = issue(newUser(), LOGIN).value();
        for (int day = 6; day <= 18; day += 6) {
            raw = rotated(raw, LOGIN.plus(Duration.ofDays(day))).value();
        }

        IssuedRefreshToken last = rotated(raw, LOGIN.plus(Duration.ofDays(24)));

        // обычный срок дал бы 31-й день, но цепочка заканчивается на 30-м
        assertThat(last.expiresAt()).isEqualTo(LOGIN.plus(MAX_LIFETIME));
        assertThat(rotate(last.value(), LOGIN.plus(MAX_LIFETIME))).isEqualTo(new Rejected(Reason.EXPIRED));
    }

    // ------------------------------------------------------------------ сборка в Spring

    @Test
    void beanFromTheContextIssuesAndRotates() {
        UUID user = newUser();

        RotationResult result = wiredService.rotate(wiredService.issue(user).value());

        assertThat(result).isInstanceOf(Rotated.class);
        assertThat(countFor(user)).isEqualTo(2);
    }
}
