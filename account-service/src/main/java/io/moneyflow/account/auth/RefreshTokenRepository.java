package io.moneyflow.account.auth;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /**
     * Чтение с блокировкой строки ({@code SELECT ... FOR UPDATE}): из двух одновременных обменов одного токена
     * второй дожидается первого и видит токен уже использованным.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from RefreshToken t where t.tokenHash = :hash")
    Optional<RefreshToken> findByTokenHashForUpdate(@Param("hash") String hash);

    /** Отзывает все ещё не отозванные токены семейства; возвращает, сколько строк изменено. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.familyId = :familyId and t.revokedAt is null")
    int revokeFamily(@Param("familyId") UUID familyId, @Param("now") Instant now);

    /**
     * Удаляет не больше {@code limit} токенов семейств, у которых вышел предельный срок. Строки, занятые другой
     * транзакцией, пропускаются. Возвращает, сколько удалено.
     */
    @Modifying
    @Query(value = """
            DELETE FROM refresh_tokens WHERE id IN (
                SELECT id FROM refresh_tokens WHERE family_expires_at < :cutoff
                ORDER BY family_expires_at LIMIT :limit FOR UPDATE SKIP LOCKED)""", nativeQuery = true)
    int deleteExpiredFamilies(@Param("cutoff") Instant cutoff, @Param("limit") int limit);
}
