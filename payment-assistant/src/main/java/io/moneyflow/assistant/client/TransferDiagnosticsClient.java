package io.moneyflow.assistant.client;

import org.springframework.core.ParameterizedTypeReference;

import java.util.UUID;

/** Состояние перевода и его событий из transfer-service. */
public class TransferDiagnosticsClient {

    private final DiagnosticsHttp http;

    TransferDiagnosticsClient(DiagnosticsHttp http) {
        this.http = http;
    }

    /** @throws DiagnosticsException в том числе NOT_FOUND, если перевода нет */
    public TransferDiagnostics find(UUID transferId) {
        return http.get(new ParameterizedTypeReference<>() {
        }, "/internal/diagnostics/transfers/{id}", transferId);
    }
}
