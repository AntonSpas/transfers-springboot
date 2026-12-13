package io.moneyflow.transfer.transfer;

import io.moneyflow.transfer.common.ApiException;
import org.springframework.http.HttpStatus;

/**
 * 503 {@code ACCOUNT_SERVICE_UNAVAILABLE}: account-service не ответил определённо. Возврат мог как состояться, так и
 * нет; перевод остаётся COMPLETED. Повторите запрос: возврат идемпотентен, повтор довершит начатое.
 */
public class AccountServiceUnavailableException extends ApiException {

    public AccountServiceUnavailableException() {
        super(HttpStatus.SERVICE_UNAVAILABLE, "ACCOUNT_SERVICE_UNAVAILABLE",
                "Account service is unavailable, repeat the request");
    }
}
