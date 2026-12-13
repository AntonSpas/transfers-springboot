package io.moneyflow.account.transfer;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/**
 * Запрос на возврат от transfer-service. initiatorId — пользователь, от имени которого transfer-service просит вернуть
 * перевод; account-service проверяет, что он владелец счёта отправителя (как для самого перевода).
 */
public record InternalReversalRequest(@NotNull UUID initiatorId) {
}
