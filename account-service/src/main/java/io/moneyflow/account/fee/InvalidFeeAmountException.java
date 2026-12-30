package io.moneyflow.account.fee;

import io.moneyflow.account.common.ApiException;
import org.springframework.http.HttpStatus;

/** 400 {@code VALIDATION_FAILED}: сумма расчёта не задана, не положительна или не помещается в NUMERIC(19,4). */
public class InvalidFeeAmountException extends ApiException {

    public InvalidFeeAmountException() {
        super(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                "Amount must be positive and have at most 15 integer digits");
    }
}
