package io.moneyflow.transfer.transfer;

import io.moneyflow.transfer.common.ApiException;
import org.springframework.http.HttpStatus;

/** 409 {@code TRANSFER_NOT_REVERSIBLE}: вернуть можно только выполненный (COMPLETED) перевод. */
public class TransferNotReversibleException extends ApiException {

    public TransferNotReversibleException(TransferStatus status) {
        super(HttpStatus.CONFLICT, "TRANSFER_NOT_REVERSIBLE",
                "Only a COMPLETED transfer can be reversed, the transfer is " + status);
    }
}
