package io.moneyflow.account.transfer;

import io.moneyflow.account.common.ApiException;
import org.springframework.http.HttpStatus;

import java.util.UUID;

/**
 * У получателя уже нет суммы перевода, а овердрафта нет. Возврат отклоняется целиком, деньги не двигаются.
 * Это 409 (конфликт с текущим состоянием счёта), а не 422 обычного перевода: запрос сам по себе корректен.
 */
public class ReversalInsufficientFundsException extends ApiException {

    public ReversalInsufficientFundsException(UUID accountId) {
        super(HttpStatus.CONFLICT, "REVERSAL_INSUFFICIENT_FUNDS",
                "Account " + accountId + " has not enough funds to return the transfer");
    }
}
