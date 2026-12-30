package io.moneyflow.account.fee;

import java.math.BigDecimal;

/**
 * Расчёт перевода до отправки: {@code amount} получит получатель, {@code total} спишется со счёта отправителя
 * ({@code amount + fee}).
 */
public record TransferFeeResponse(BigDecimal amount, String currency, BigDecimal fee, BigDecimal total) {
}
