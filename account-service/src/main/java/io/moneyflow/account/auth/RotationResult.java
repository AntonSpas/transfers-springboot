package io.moneyflow.account.auth;

import java.util.UUID;

/**
 * Итог обмена refresh-токена. Отказ возвращается значением, а не исключением: исключение откатило бы транзакцию,
 * а при отказе в ней может понадобиться сохранить изменения (отзыв семейства при повторном использовании).
 */
public sealed interface RotationResult {

    record Rotated(UUID userId, IssuedRefreshToken token) implements RotationResult {
    }

    record Rejected(Reason reason) implements RotationResult {
    }

    /** Причина для логики и тестов. Клиенту все причины должны выглядеть одинаково. */
    enum Reason {
        UNKNOWN,
        EXPIRED,
        USED,
        REVOKED
    }
}
