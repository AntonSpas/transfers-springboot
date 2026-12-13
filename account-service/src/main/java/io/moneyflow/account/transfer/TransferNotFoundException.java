package io.moneyflow.account.transfer;

import io.moneyflow.account.common.ApiException;
import org.springframework.http.HttpStatus;

import java.util.UUID;

/** По этому transferId в account-service нет проводок перевода: возвращать нечего. */
public class TransferNotFoundException extends ApiException {

    public TransferNotFoundException(UUID transferId) {
        super(HttpStatus.NOT_FOUND, "TRANSFER_NOT_FOUND", "Transfer not found: " + transferId);
    }
}
