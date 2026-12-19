package io.moneyflow.account.account;

import io.moneyflow.account.common.ApiException;
import org.springframework.http.HttpStatus;

/** 400 {@code VALIDATION_FAILED}: почта или валюта поиска получателя пусты или имеют неверный вид. От данных пользователей не зависит. */
public class InvalidLookupParameterException extends ApiException {

    public InvalidLookupParameterException(String message) {
        super(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
    }
}
