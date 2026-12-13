package io.moneyflow.assistant.client;

import org.springframework.core.ParameterizedTypeReference;

import java.util.UUID;

/** Журналы ledger перевода из account-service. */
public class LedgerDiagnosticsClient {

    private final DiagnosticsHttp http;

    LedgerDiagnosticsClient(DiagnosticsHttp http) {
        this.http = http;
    }

    /** @throws DiagnosticsException если данные получить не удалось */
    public LedgerDiagnostics find(UUID transferId) {
        return http.get(new ParameterizedTypeReference<>() {
        }, "/internal/diagnostics/transfers/{id}/ledger", transferId);
    }
}
