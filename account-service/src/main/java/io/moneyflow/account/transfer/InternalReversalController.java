package io.moneyflow.account.transfer;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Внутренний API возврата для transfer-service. 201 — возврат выполнен сейчас, 200 — повтор, возвращён сохранённый
 * результат. 403 — initiatorId не владелец счёта отправителя; 404 — такого перевода нет; 409 — у получателя не хватает
 * денег или окно возврата прошло. Во всех отказах деньги не двигаются.
 */
@RestController
@RequestMapping("/internal/transfers")
public class InternalReversalController {

    private final TransferReversalService service;

    public InternalReversalController(TransferReversalService service) {
        this.service = service;
    }

    @PostMapping("/{transferId}/reversal")
    public ResponseEntity<InternalReversalResponse> reverse(@PathVariable UUID transferId,
                                                            @Valid @RequestBody InternalReversalRequest request) {
        ReversalOutcome outcome = service.reverse(transferId, request.initiatorId());
        HttpStatus status = outcome.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(InternalReversalResponse.from(outcome));
    }
}
