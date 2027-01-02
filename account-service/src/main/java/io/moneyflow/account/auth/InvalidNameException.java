package io.moneyflow.account.auth;

import io.moneyflow.account.common.ApiException;
import org.springframework.http.HttpStatus;

public class InvalidNameException extends ApiException {

    public InvalidNameException(String message) {
        super(HttpStatus.BAD_REQUEST, "INVALID_NAME", message);
    }
}
