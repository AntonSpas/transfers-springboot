package io.moneyflow.assistant.diagnosis;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DiagnosisLogTextTest {

    @Test
    void unparsedAnswerHasNoText() {
        assertThat(DiagnosisService.describe(null)).contains("не разобран");
    }

    @Test
    void codeExplanationAndEvidenceAreShortened() {
        Diagnosis diagnosis = new Diagnosis(DiagnosisCode.OK, "а".repeat(500) + "\nконец", List.of(
                new Evidence(Source.TRANSFER, "id-1", "status", "REVERSED"),
                new Evidence(Source.LEDGER, "id-2", "kind", "TRANSFER")));

        String text = DiagnosisService.describe(diagnosis);

        assertThat(text).startsWith("код OK, объяснение «" + "а".repeat(300) + "…»")
                .contains("; TRANSFER.status=REVERSED", "; LEDGER.kind=TRANSFER")
                .doesNotContain("\n", "конец");
    }

    @Test
    void longEvidenceListIsCounted() {
        List<Evidence> evidence = java.util.stream.IntStream.range(0, 9)
                .mapToObj(i -> new Evidence(Source.TRANSFER, "id", "f" + i, "v")).toList();

        assertThat(DiagnosisService.describe(new Diagnosis(DiagnosisCode.OK, "x", evidence)))
                .contains("TRANSFER.f5=v").doesNotContain("f6").endsWith("; ещё 3");
    }
}
