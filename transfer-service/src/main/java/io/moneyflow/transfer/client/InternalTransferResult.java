package io.moneyflow.transfer.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Успешный ответ account-service (201 или 200). Из тела нужны идентификаторы (владельцы счетов идут в события)
 * и комиссия, которую account-service посчитал и списал. Остальные поля (суммы, проводки) игнорируются,
 * чтобы добавление полей в account-service не ломало этот клиент.
 *
 * @param fee комиссия сверх суммы перевода; ответ account-service без поля (старая версия при поэтапном обновлении)
 *            читается как 0
 * @param fromOwnerName сокращённое имя отправителя («Анна П.») или {@code null}
 * @param toOwnerName   то же для получателя
 * @param reversibleUntil до какого момента перевод можно вернуть или {@code null}
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InternalTransferResult(
        UUID transferId,
        UUID fromOwnerId,
        UUID toOwnerId,
        BigDecimal fee,
        String fromOwnerName,
        String toOwnerName,
        Instant reversibleUntil
) {

    public InternalTransferResult {
        if (fee == null) {
            fee = BigDecimal.ZERO;
        } else if (fee.signum() < 0) {
            throw new IllegalArgumentException("fee must not be negative");
        }
    }

    /** Ответ без имён. */
    public InternalTransferResult(UUID transferId, UUID fromOwnerId, UUID toOwnerId, BigDecimal fee) {
        this(transferId, fromOwnerId, toOwnerId, fee, null, null, null);
    }

    /** Ответ без срока возврата. */
    public InternalTransferResult(UUID transferId, UUID fromOwnerId, UUID toOwnerId, BigDecimal fee,
                                  String fromOwnerName, String toOwnerName) {
        this(transferId, fromOwnerId, toOwnerId, fee, fromOwnerName, toOwnerName, null);
    }

    // имена не должны попадать в логи
    @Override
    public String toString() {
        return "InternalTransferResult[transferId=" + transferId + "]";
    }
}
