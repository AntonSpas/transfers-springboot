package io.moneyflow.account.auth;

import io.moneyflow.account.audit.AuditActions;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.auth.RotationResult.Reason;
import io.moneyflow.account.auth.RotationResult.Rejected;
import io.moneyflow.account.auth.RotationResult.Rotated;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Выдача и ротация refresh-токенов. Токен непрозрачный: 256 случайных бит в base64url, в базе только SHA-256.
 * Соль и медленный хэш (как у паролей) не нужны: перебрать 256 случайных бит нельзя.
 */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);
    private static final int TOKEN_BYTES = 32;
    /** 32 байта в base64url без дополнения — ровно 43 символа. */
    private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final RefreshTokenRepository tokens;
    private final RefreshTokenProperties properties;
    private final Clock clock;
    private final AuditService audit;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenService(RefreshTokenRepository tokens, RefreshTokenProperties properties, Clock clock,
                               AuditService audit) {
        this.tokens = tokens;
        this.properties = properties;
        this.clock = clock;
        this.audit = audit;
    }

    /** Первый токен нового семейства: вызывается после успешной проверки пароля или регистрации. */
    @Transactional
    public IssuedRefreshToken issue(UUID userId) {
        Instant now = now();
        return create(userId, UUID.randomUUID(), null, now, now.plus(properties.maxLifetime()));
    }

    /**
     * Обменивает действующий токен на следующий в том же семействе; прежний помечается использованным.
     * Пометка и новая запись сохраняются одной транзакцией.
     *
     * <p>Строка токена читается с блокировкой, поэтому из двух одновременных обменов одного токена успешен один.
     * Второй видит токен использованным и получает {@code USED}: это неотличимо от кражи, поэтому всё семейство
     * отзывается (в том числе токен, который только что получил победитель), и запись попадает в аудит.
     * Отказ возвращается значением, а не исключением, чтобы отзыв и аудит зафиксировались вместе с транзакцией.
     */
    @Transactional
    public RotationResult rotate(String rawToken) {
        if (rawToken == null || !TOKEN_FORMAT.matcher(rawToken).matches()) {
            return new Rejected(Reason.UNKNOWN);
        }
        Optional<RefreshToken> found = tokens.findByTokenHashForUpdate(hash(rawToken));
        if (found.isEmpty()) {
            return new Rejected(Reason.UNKNOWN);
        }
        RefreshToken current = found.get();
        if (current.getRevokedAt() != null) {
            return new Rejected(Reason.REVOKED);
        }
        // раньше проверки срока: повторное предъявление использованного токена — признак кражи, даже если он истёк
        Instant now = now();
        if (current.getUsedAt() != null) {
            int revoked = tokens.revokeFamily(current.getFamilyId(), now);
            audit.record(current.getUserId(), AuditActions.REFRESH_TOKEN_REUSE, "USER", current.getUserId(),
                    Map.of("familyId", current.getFamilyId().toString(), "revokedTokens", revoked));
            log.warn("Refresh token reuse detected for user {}: family {} revoked ({} tokens)",
                    current.getUserId(), current.getFamilyId(), revoked);
            return new Rejected(Reason.USED);
        }
        if (current.isExpiredAt(now)) {
            return new Rejected(Reason.EXPIRED);
        }
        current.markUsed(now);
        IssuedRefreshToken next = create(current.getUserId(), current.getFamilyId(), current.getId(),
                now, current.getFamilyExpiresAt());
        return new Rotated(current.getUserId(), next);
    }

    /**
     * Выход: отзывает всё семейство, к которому относится токен (использованный или истёкший тоже подходит).
     *
     * @return {@code false}, если такого токена нет; повтор для уже отозванного семейства возвращает {@code true}
     *         и ничего не меняет
     */
    @Transactional
    public boolean revokeFamilyOf(String rawToken) {
        if (rawToken == null || !TOKEN_FORMAT.matcher(rawToken).matches()) {
            return false;
        }
        Optional<RefreshToken> found = tokens.findByTokenHash(hash(rawToken));
        if (found.isEmpty()) {
            return false;
        }
        RefreshToken token = found.get();
        int revoked = tokens.revokeFamily(token.getFamilyId(), now());
        if (revoked > 0) {
            audit.record(token.getUserId(), AuditActions.REFRESH_TOKEN_REVOKE, "USER", token.getUserId(),
                    Map.of("familyId", token.getFamilyId().toString(), "revokedTokens", revoked));
        }
        return true;
    }

    private IssuedRefreshToken create(UUID userId, UUID familyId, UUID previousId,
                                      Instant now, Instant familyExpiresAt) {
        Instant expiresAt = now.plus(properties.ttl());
        if (expiresAt.isAfter(familyExpiresAt)) {
            expiresAt = familyExpiresAt;
        }
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tokens.save(new RefreshToken(hash(value), familyId, userId, previousId, now, expiresAt, familyExpiresAt));
        return new IssuedRefreshToken(value, expiresAt);
    }

    /** Точность как у TIMESTAMPTZ: значение в ответе совпадает с тем, что прочитается из базы. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    static String hash(String rawToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
