package io.moneyflow.transfer.transfer;

import io.moneyflow.transfer.common.ApiException;
import org.springframework.http.HttpStatus;

/** 400 {@code INVALID_LIST_PARAMETER}: неверное значение параметра списка переводов (direction, период). */
public class InvalidListParameterException extends ApiException {

    public InvalidListParameterException(String message) {
        super(HttpStatus.BAD_REQUEST, "INVALID_LIST_PARAMETER", message);
    }
}
