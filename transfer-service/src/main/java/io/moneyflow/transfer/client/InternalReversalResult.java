package io.moneyflow.transfer.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Успешный ответ account-service на возврат (201 или 200). Нужны идентификаторы, владельцы счетов и суммы
 * (они пойдут в событие возврата); остальные поля игнорируются, чтобы новые поля в account-service не ломали клиент.
 *
 * @param amount сумма исходного перевода, которую вернул получатель
 * @param fee    комиссия исходного перевода, возвращённая отправителю
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InternalReversalResult(
        UUID transferId,
        UUID fromOwnerId,
        UUID toOwnerId,
        BigDecimal amount,
        BigDecimal fee
) {
}
