package io.moneyflow.transfer.transfer;

import io.moneyflow.transfer.common.ApiException;
import org.springframework.http.HttpStatus;

/**
 * 409: account-service отказал в возврате. Код отказа ({@code REVERSAL_INSUFFICIENT_FUNDS},
 * {@code REVERSAL_WINDOW_EXPIRED}) передаётся клиенту как есть. Деньги не двигались, перевод остался COMPLETED;
 * автоматически возврат не повторяется.
 */
public class ReversalRefusedException extends ApiException {

    public ReversalRefusedException(String code) {
        super(HttpStatus.CONFLICT, code, "The transfer cannot be reversed: " + code);
    }
}
