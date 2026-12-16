package io.moneyflow.assistant.web;

import io.moneyflow.assistant.diagnosis.Diagnosis;
import io.moneyflow.assistant.diagnosis.DiagnosisService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class DiagnosisController {

    public record DiagnosisRequest(@NotNull UUID transferId) {
    }

    private final DiagnosisService service;

    public DiagnosisController(DiagnosisService service) {
        this.service = service;
    }

    @PostMapping("/diagnoses")
    public Diagnosis diagnose(@Valid @RequestBody DiagnosisRequest request) {
        return service.diagnose(request.transferId());
    }
}
