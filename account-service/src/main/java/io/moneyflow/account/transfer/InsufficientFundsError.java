package io.moneyflow.account.transfer;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * Ответ внутреннего API на {@code INSUFFICIENT_FUNDS}: обычные поля ошибки и сокращённое имя получателя, чтобы
 * transfer-service сохранил его и у отклонённого перевода.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record InsufficientFundsError(Instant timestamp, int status, String code, String message, String toOwnerName) {

    // имя не должно попадать в логи
    @Override
    public String toString() {
        return "InsufficientFundsError[status=" + status + ", code=" + code + "]";
    }
}
