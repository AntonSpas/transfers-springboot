package io.moneyflow.account.transfer;

import java.time.Instant;
import org.springframework.web.bind.annotation.ExceptionHandler;
import io.moneyflow.account.auth.PublicNames;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Внутренний API для transfer-service, клиентам напрямую не предназначен.
 * 201 — перевод выполнен сейчас, 200 — повторный вызов с тем же transferId, возвращён сохранённый результат.
 * 403 — fromAccountId не принадлежит пользователю initiatorId.
 */
@RestController
@RequestMapping("/internal/transfers")
public class InternalTransferController {

    private final TransferService service;
    private final PublicNames names;
    private final ReversalProperties reversal;

    public InternalTransferController(TransferService service, PublicNames names, ReversalProperties reversal) {
        this.service = service;
        this.names = names;
        this.reversal = reversal;
    }

    @PostMapping
    public ResponseEntity<InternalTransferResponse> transfer(@Valid @RequestBody InternalTransferRequest request) {
        TransferOutcome outcome = service.transfer(request.transferId(), request.initiatorId(),
                request.fromAccountId(), request.toAccountId(), request.amount(), request.currency());
        HttpStatus status = outcome.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(InternalTransferResponse.from(outcome, request.currency(),
                names.of(outcome.fromOwnerId()), names.of(outcome.toOwnerId()),
                reversal.deadline(outcome.result().debit().getCreatedAt())));
    }

    /** Свой обработчик вместо общего: к коду ошибки добавляется имя получателя. */
    @ExceptionHandler(InsufficientFundsException.class)
    public ResponseEntity<InsufficientFundsError> insufficientFunds(InsufficientFundsException ex) {
        return ResponseEntity.status(ex.getStatus()).body(new InsufficientFundsError(Instant.now(),
                ex.getStatus().value(), ex.getCode(), ex.getMessage(), names.of(ex.getToOwnerId())));
    }
}
