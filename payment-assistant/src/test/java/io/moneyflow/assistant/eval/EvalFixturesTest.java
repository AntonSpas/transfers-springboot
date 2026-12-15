package io.moneyflow.assistant.eval;

import io.moneyflow.assistant.diagnosis.DiagnosisCode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Обычный тест (без модели): наборы читаются, а сводка считается верно. */
class EvalFixturesTest {

    @Test
    void everyCaseIsReadable() throws IOException {
        List<EvalCase> cases = EvalCase.loadAll(Path.of(EvalCase.ROOT));

        assertThat(cases).isNotEmpty();
        assertThat(cases).allSatisfy(evalCase -> {
            assertThat(evalCase.expected()).isNotNull().isNotEqualTo(DiagnosisCode.UNVERIFIED);
            assertThat(evalCase.description()).isNotBlank();
            assertThat(evalCase.transfer().id()).isNotNull();
        });
        assertThat(cases).extracting(EvalCase::name).doesNotHaveDuplicates();
    }

    @Test
    void notificationsAreKeyedByEventsOfTheTransfer() throws IOException {
        for (EvalCase evalCase : EvalCase.loadAll(Path.of(EvalCase.ROOT))) {
            if (evalCase.notifications() != null) {
                var events = evalCase.transfer().events().stream().map(event -> event.id()).toList();
                assertThat(events).as(evalCase.name()).containsAll(evalCase.notifications().keySet());
            }
        }
    }

    @Test
    void summaryCountsOnlyRecordedRuns() {
        EvalReport report = new EvalReport("test-model");
        report.add(new EvalReport.Run("01", DiagnosisCode.OK, "OK", 2, Duration.ofSeconds(10)));
        report.add(new EvalReport.Run("01", DiagnosisCode.OK, "UNVERIFIED", 4, Duration.ofSeconds(30)));
        report.add(new EvalReport.Run("02", DiagnosisCode.FEE_MISMATCH, "OK", 2, Duration.ofSeconds(20)));
        report.add(new EvalReport.Run("02", DiagnosisCode.FEE_MISMATCH, "DIAGNOSIS_TIMEOUT", 1,
                Duration.ofSeconds(20)));

        assertThat(report.correctShare()).isEqualTo(0.25);
        assertThat(report.unverifiedShare()).isEqualTo(0.25);
        assertThat(report.averageToolCalls()).isEqualTo(2.25);
        assertThat(report.averageSeconds()).isEqualTo(20);
        assertThat(report.render()).contains("Прогонов: 4", "Верный код: 25.0%", "| 01 | OK | 1/2 | 1 |",
                "| 02 | FEE_MISMATCH | 0/2 | 0 |", "OK, DIAGNOSIS_TIMEOUT");
    }

    @Test
    void emptyReportDoesNotDivideByZero() {
        EvalReport report = new EvalReport("m");

        assertThat(report.correctShare()).isZero();
        assertThat(report.averageSeconds()).isZero();
    }
}
