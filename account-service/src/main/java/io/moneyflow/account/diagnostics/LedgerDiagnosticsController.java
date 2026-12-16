package io.moneyflow.account.diagnostics;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Только чтение, доступ по X-Diagnostics-Token (DiagnosticsSecurityConfig). */
@RestController
@RequestMapping("/internal/diagnostics/transfers")
class LedgerDiagnosticsController {

    private final LedgerDiagnosticsService service;

    LedgerDiagnosticsController(LedgerDiagnosticsService service) {
        this.service = service;
    }

    @GetMapping("/{transferId}/ledger")
    LedgerDiagnosticsResponse ledger(@PathVariable UUID transferId) {
        return service.find(transferId);
    }
}
