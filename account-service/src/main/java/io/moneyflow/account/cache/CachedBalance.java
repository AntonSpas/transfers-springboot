package io.moneyflow.account.cache;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Значение в кэше: владелец нужен для проверки доступа при попадании, {@code version} — для отказа от записи
 * более старого значения. Деньги из кэша не читаются никогда: им доступен только ответ на GET баланса.
 */
public record CachedBalance(UUID ownerId, String currency, BigDecimal balance, long version) {
}
