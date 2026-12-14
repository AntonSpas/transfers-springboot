package io.moneyflow.assistant.diagnosis;

import java.util.List;
import java.util.Objects;

/** Диагноз: то, что модель обязана вернуть, и то, что получает вызывающий. */
public record Diagnosis(DiagnosisCode code, String explanation, List<Evidence> evidence) {

    public Diagnosis {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(explanation, "explanation");
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }
}
