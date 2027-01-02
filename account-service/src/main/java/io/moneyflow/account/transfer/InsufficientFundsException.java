package io.moneyflow.account.transfer;

import io.moneyflow.account.common.ApiException;
import org.springframework.http.HttpStatus;

import java.util.UUID;

public class InsufficientFundsException extends ApiException {

    private final UUID toOwnerId;

    public InsufficientFundsException(UUID accountId, UUID toOwnerId) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_FUNDS", "Insufficient funds on account " + accountId);
        this.toOwnerId = toOwnerId;
    }

    /** Владелец счёта получателя: к моменту проверки остатка оба счёта уже найдены. */
    public UUID getToOwnerId() {
        return toOwnerId;
    }
}
