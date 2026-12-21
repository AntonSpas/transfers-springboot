package io.moneyflow.account.auth;

import io.moneyflow.account.audit.AuditActions;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.auth.RotationResult.Reason;
import io.moneyflow.account.auth.RotationResult.Rejected;
import io.moneyflow.account.auth.RotationResult.Rotated;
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
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Повтор использованного токена, выход, гонка двух обменов. Сервис из контекста, часы реальные. */
class RefreshTokenReuseTest extends IntegrationTestBase {

    @Autowired
    private RefreshTokenService service;
    @Autowired
    private RefreshTokenRepository tokens;
    @Autowired
    private PlatformTransactionManager txManager;
    @Autowired
    private AuditService audit;

    private String rotated(String raw) {
        RotationResult result = service.rotate(raw);
        assertThat(result).isInstanceOf(Rotated.class);
        return ((Rotated) result).token().value();
    }

    private RefreshToken stored(String raw) {
        return tokens.findByTokenHash(RefreshTokenService.hash(raw)).orElseThrow();
    }

    private int unrevoked(UUID familyId) {
        return jdbc.queryForObject("select count(*) from refresh_tokens where family_id = ? and revoked_at is null",
                Integer.class, familyId);
    }

    private int total(UUID familyId) {
        return jdbc.queryForObject("select count(*) from refresh_tokens where family_id = ?", Integer.class, familyId);
    }

    // ------------------------------------------------------------------ повтор использованного токена

    @Test
    void reuseRevokesTheWholeFamilyAndIsAudited() {
        UUID user = newUser();
        String first = service.issue(user).value();
        String second = rotated(first);
        UUID family = stored(first).getFamilyId();

        assertThat(service.rotate(first)).isEqualTo(new Rejected(Reason.USED));

        assertThat(total(family)).isEqualTo(2);
        assertThat(unrevoked(family)).isZero();
        // легитимный владелец тоже теряет сессию: токен second отозван
        assertThat(service.rotate(second)).isEqualTo(new Rejected(Reason.REVOKED));
        assertThat(countAudit(AuditActions.REFRESH_TOKEN_REUSE, user)).isEqualTo(1);
        String details = jdbc.queryForObject(
                "select details::text from audit_log where action = ? and entity_id = ?", String.class,
                AuditActions.REFRESH_TOKEN_REUSE, user);
        assertThat(details).contains(family.toString()).doesNotContain(first).doesNotContain(second);
    }

    @Test
    void reuseDoesNotTouchOtherFamiliesOfTheSameUser() {
        UUID user = newUser();
        String phone = service.issue(user).value();
        String laptop = service.issue(user).value();
        rotated(phone);

        service.rotate(phone);

        assertThat(unrevoked(stored(laptop).getFamilyId())).isEqualTo(1);
        assertThat(service.rotate(laptop)).isInstanceOf(Rotated.class);
    }

    @Test
    void repeatedReplayAfterRevocationIsRevokedAndNotAuditedAgain() {
        UUID user = newUser();
        String first = service.issue(user).value();
        rotated(first);
        service.rotate(first);

        assertThat(service.rotate(first)).isEqualTo(new Rejected(Reason.REVOKED));

        assertThat(countAudit(AuditActions.REFRESH_TOKEN_REUSE, user)).isEqualTo(1);
    }

    @Test
    void unknownAndExpiredTokensDoNotRevokeAnything() {
        UUID user = newUser();
        Instant login = Instant.now().minus(Duration.ofDays(8)).truncatedTo(ChronoUnit.MICROS);
        RefreshTokenService past = new RefreshTokenService(tokens,
                new RefreshTokenProperties(Duration.ofDays(7), Duration.ofDays(30)),
                Clock.fixed(login, ZoneOffset.UTC), audit);
        String old = new TransactionTemplate(txManager).execute(status -> past.issue(user)).value();
        UUID family = stored(old).getFamilyId();

        assertThat(service.rotate(old)).isEqualTo(new Rejected(Reason.EXPIRED));
        assertThat(service.rotate("B".repeat(43))).isEqualTo(new Rejected(Reason.UNKNOWN));

        assertThat(unrevoked(family)).isEqualTo(1);
        assertThat(countAudit(AuditActions.REFRESH_TOKEN_REUSE, user)).isZero();
    }

    // ------------------------------------------------------------------ выход

    @Test
    void logoutRevokesTheFamilyAndIsAudited() {
        UUID user = newUser();
        String first = service.issue(user).value();
        String second = rotated(first);
        UUID family = stored(first).getFamilyId();

        assertThat(service.revokeFamilyOf(second)).isTrue();

        assertThat(unrevoked(family)).isZero();
        assertThat(service.rotate(second)).isEqualTo(new Rejected(Reason.REVOKED));
        assertThat(countAudit(AuditActions.REFRESH_TOKEN_REVOKE, user)).isEqualTo(1);
    }

    @Test
    void logoutWithAnAlreadyUsedTokenStillRevokesTheFamily() {
        UUID user = newUser();
        String first = service.issue(user).value();
        rotated(first);

        assertThat(service.revokeFamilyOf(first)).isTrue();

        assertThat(unrevoked(stored(first).getFamilyId())).isZero();
        assertThat(countAudit(AuditActions.REFRESH_TOKEN_REUSE, user)).isZero();
    }

    @Test
    void repeatedLogoutIsHarmlessAndNotAuditedTwice() {
        UUID user = newUser();
        String raw = service.issue(user).value();
        service.revokeFamilyOf(raw);

        assertThat(service.revokeFamilyOf(raw)).isTrue();

        assertThat(countAudit(AuditActions.REFRESH_TOKEN_REVOKE, user)).isEqualTo(1);
    }

    @Test
    void logoutDoesNotTouchOtherFamilies() {
        UUID user = newUser();
        String phone = service.issue(user).value();
        String laptop = service.issue(user).value();

        service.revokeFamilyOf(phone);

        assertThat(service.rotate(laptop)).isInstanceOf(Rotated.class);
    }

    @Test
    void logoutWithUnknownOrMalformedTokenReturnsFalse() {
        assertThat(service.revokeFamilyOf("C".repeat(43))).isFalse();
        assertThat(service.revokeFamilyOf("short")).isFalse();
        assertThat(service.revokeFamilyOf(null)).isFalse();
    }

    // ------------------------------------------------------------------ гонка

    @Test
    void ofTwoConcurrentRotationsOnlyOneSucceeds() throws Exception {
        UUID user = newUser();
        String raw = service.issue(user).value();
        UUID family = stored(raw).getFamilyId();

        List<RotationResult> results = runConcurrently(2, i -> () -> service.rotate(raw));

        assertThat(results.stream().filter(Rotated.class::isInstance).count()).isEqualTo(1);
        assertThat(results.stream().filter(r -> r.equals(new Rejected(Reason.USED))).count()).isEqualTo(1);
        // новый токен выдан один (плюс исходный), а проигравший запрос отозвал семейство: без льготы для вкладок
        assertThat(total(family)).isEqualTo(2);
        assertThat(unrevoked(family)).isZero();
        assertThat(countAudit(AuditActions.REFRESH_TOKEN_REUSE, user)).isEqualTo(1);
    }

    @Test
    void ofManyConcurrentRotationsExactlyOneSucceeds() throws Exception {
        UUID user = newUser();
        String raw = service.issue(user).value();
        UUID family = stored(raw).getFamilyId();

        List<RotationResult> results = runConcurrently(8, i -> () -> service.rotate(raw));

        assertThat(results.stream().filter(Rotated.class::isInstance).count()).isEqualTo(1);
        assertThat(results.stream().filter(Rejected.class::isInstance).count()).isEqualTo(7);
        assertThat(total(family)).isEqualTo(2);
        assertThat(unrevoked(family)).isZero();
    }
}
