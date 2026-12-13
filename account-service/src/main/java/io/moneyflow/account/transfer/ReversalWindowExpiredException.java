package io.moneyflow.account.transfer;

import io.moneyflow.account.common.ApiException;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.util.UUID;

/** Окно возврата прошло: перевод был выполнен слишком давно. Деньги не двигаются. */
public class ReversalWindowExpiredException extends ApiException {

    public ReversalWindowExpiredException(UUID transferId, Duration window) {
        super(HttpStatus.CONFLICT, "REVERSAL_WINDOW_EXPIRED",
                "Transfer " + transferId + " can be reversed only within " + window);
    }
}
