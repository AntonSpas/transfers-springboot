package io.moneyflow.transfer.diagnostics;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Только чтение, доступ по X-Diagnostics-Token (DiagnosticsSecurityConfig). Владелец перевода не проверяется. */
@RestController
@RequestMapping("/internal/diagnostics/transfers")
class TransferDiagnosticsController {

    private final TransferDiagnosticsService service;

    TransferDiagnosticsController(TransferDiagnosticsService service) {
        this.service = service;
    }

    @GetMapping("/{id}")
    TransferDiagnosticsResponse get(@PathVariable UUID id) {
        return service.find(id);
    }
}
