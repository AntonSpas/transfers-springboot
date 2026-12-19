package io.moneyflow.account.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** Запись о выданном refresh-токене. Значения токена здесь нет, только его SHA-256. */
@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {

    @Id
    private UUID id;

    @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
    private String tokenHash;

    @Column(name = "family_id", nullable = false, updatable = false)
    private UUID familyId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "previous_id", updatable = false)
    private UUID previousId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "family_expires_at", nullable = false, updatable = false)
    private Instant familyExpiresAt;

    @Column(name = "used_at")
    private Instant usedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected RefreshToken() {
        // для JPA
    }

    RefreshToken(String tokenHash, UUID familyId, UUID userId, UUID previousId,
                 Instant createdAt, Instant expiresAt, Instant familyExpiresAt) {
        this.id = UUID.randomUUID();
        this.tokenHash = tokenHash;
        this.familyId = familyId;
        this.userId = userId;
        this.previousId = previousId;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.familyExpiresAt = familyExpiresAt;
    }

    void markUsed(Instant now) {
        if (usedAt != null || revokedAt != null) {
            throw new IllegalStateException("refresh token " + id + " is already used or revoked");
        }
        usedAt = now;
    }

    /** Токен действует до {@code expiresAt}, не включая сам этот момент. */
    boolean isExpiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public UUID getId() {
        return id;
    }

    public UUID getFamilyId() {
        return familyId;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getPreviousId() {
        return previousId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getFamilyExpiresAt() {
        return familyExpiresAt;
    }

    public Instant getUsedAt() {
        return usedAt;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }
}
