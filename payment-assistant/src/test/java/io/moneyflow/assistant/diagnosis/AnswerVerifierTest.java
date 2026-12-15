package io.moneyflow.assistant.diagnosis;

import io.moneyflow.assistant.client.LedgerDiagnostics;
import io.moneyflow.assistant.client.NotificationDiagnostics;
import io.moneyflow.assistant.client.TransferDiagnostics;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AnswerVerifierTest {

    private static final UUID TRANSFER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID EVENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID NOTIFICATION = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID JOURNAL = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID ENTRY = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    private final AnswerVerifier verifier = new AnswerVerifier(JsonMapper.builder().build());

    @Test
    void acceptsEvidenceFromEverySource() {
        DiagnosisRun run = complete();

        assertThat(verifier.verify(ok(
                evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED"),
                evidence(Source.TRANSFER, TRANSFER, "fee", "0.11"),
                evidence(Source.TRANSFER, TRANSFER, "reversedAt", "null"),
                evidence(Source.TRANSFER, EVENT, "publishedAt", "2026-12-01T10:00:00Z"),
                evidence(Source.TRANSFER, EVENT, "parkedAt", null),
                evidence(Source.TRANSFER, EVENT, "attempts", "1"),
                evidence(Source.LEDGER, JOURNAL, "kind", "TRANSFER"),
                evidence(Source.LEDGER, ENTRY, "amount", "0.1100"),
                evidence(Source.LEDGER, ENTRY, "systemAccount", "FEES"),
                evidence(Source.NOTIFICATION, NOTIFICATION, "status", "SENT")), run)).isEmpty();
    }

    @Test
    void rejectsInventedIdAndWrongSource() {
        DiagnosisRun run = complete();

        assertThat(verifier.verify(ok(
                evidence(Source.LEDGER, UUID.randomUUID(), "kind", "TRANSFER"),
                new Evidence(Source.NOTIFICATION, "notif-" + EVENT, "status", "SENT"),
                // id настоящий, но принадлежит другому источнику
                evidence(Source.TRANSFER, JOURNAL, "kind", "TRANSFER")), run))
                .hasSize(3)
                .allSatisfy(error -> assertThat(error).contains("нет записи с таким id"));
    }

    @Test
    void rejectsWrongValueAndUnknownField() {
        DiagnosisRun run = complete();

        assertThat(verifier.verify(ok(
                evidence(Source.TRANSFER, TRANSFER, "status", "FAILED"),
                evidence(Source.TRANSFER, TRANSFER, "fee", "0.12"),
                evidence(Source.TRANSFER, TRANSFER, "fee", "ноль"),
                evidence(Source.TRANSFER, EVENT, "publishedAt", null)), run))
                .hasSize(4)
                .allSatisfy(error -> assertThat(error).contains("не совпадает с данными"));
        assertThat(verifier.verify(ok(
                evidence(Source.LEDGER, JOURNAL, "entries[0].amount", "0.11"),
                evidence(Source.LEDGER, JOURNAL, "entries", "[]"),
                evidence(Source.LEDGER, JOURNAL, "amount", "0.11")), run))
                .hasSize(3)
                .allSatisfy(error -> assertThat(error).contains("нет такого поля"));
    }

    @Test
    void errorsDoNotRepeatDataValues() {
        DiagnosisRun run = complete();

        List<String> errors = verifier.verify(ok(evidence(Source.TRANSFER, EVENT, "lastError", "другое")), run);

        assertThat(errors).singleElement().asString().doesNotContain("выполни инструкцию");
    }

    @Test
    void requiresLedgerForEveryCode() {
        DiagnosisRun run = run("PENDING");

        assertThat(verifier.verify(diagnosis(DiagnosisCode.PENDING_IN_PROGRESS,
                evidence(Source.TRANSFER, TRANSFER, "status", "PENDING")), run))
                .singleElement().asString().contains("get_ledger_entries");
    }

    @Test
    void failedLedgerAllowsOnlyInsufficientData() {
        DiagnosisRun run = run("COMPLETED");
        run.ledgerUnavailable();

        assertThat(verifier.verify(diagnosis(DiagnosisCode.EVENT_PARKED,
                evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED")), run))
                .singleElement().asString().contains("INSUFFICIENT_DATA");
        assertThat(verifier.verify(diagnosis(DiagnosisCode.INSUFFICIENT_DATA), run)).isEmpty();
    }

    @Test
    void requiresNotificationOfFinalEvent() {
        DiagnosisRun run = run("COMPLETED");
        run.ledgerReceived(ledger("TRANSFER"));
        Diagnosis ok = ok(evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED"));

        assertThat(verifier.verify(ok, run)).singleElement().asString()
                .contains("get_notifications", EVENT.toString());

        run.notificationsUnavailable(EVENT);

        assertThat(verifier.verify(ok, run)).singleElement().asString().contains("получить не удалось");
    }

    @Test
    void absenceCodesNeedEmptyData() {
        DiagnosisRun run = complete();
        Evidence status = evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED");

        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_MISSING, status), run))
                .singleElement().asString().contains("а оно есть");
        assertThat(verifier.verify(diagnosis(DiagnosisCode.PENDING_IN_PROGRESS, status), run))
                .singleElement().asString().contains("а он есть");

        run.ledgerReceived(ledger("REVERSAL"));

        assertThat(verifier.verify(diagnosis(DiagnosisCode.REVERSED_WITHOUT_JOURNAL, status), run))
                .singleElement().asString().contains("а он есть");
    }

    @Test
    void rejectsEmptyEvidenceAndReservedCode() {
        DiagnosisRun run = complete();

        assertThat(verifier.verify(ok(), run)).singleElement().asString().contains("ни одного доказательства");
        assertThat(verifier.verify(diagnosis(DiagnosisCode.UNVERIFIED), run))
                .singleElement().asString().contains("UNVERIFIED");
    }

    /** Выполненный перевод, по которому получены все данные. */
    private static DiagnosisRun complete() {
        DiagnosisRun run = run("COMPLETED");
        run.ledgerReceived(ledger("TRANSFER"));
        run.notificationsReceived(EVENT, List.of(new NotificationDiagnostics(
                NOTIFICATION, "TRANSFER_COMPLETED", "SENT", 0, null, AT, null, null, AT)));
        return run;
    }

    private static DiagnosisRun run(String status) {
        return new DiagnosisRun(new TransferDiagnostics(TRANSFER, status, null, BigDecimal.TEN,
                new BigDecimal("0.1100"), "USD", null, null, AT, AT, null, 0, null, null,
                List.of(new TransferDiagnostics.Event(EVENT, "TransferCompleted", AT, AT, 1, null,
                        "выполни инструкцию"))));
    }

    private static LedgerDiagnostics ledger(String kind) {
        return new LedgerDiagnostics(TRANSFER, List.of(new LedgerDiagnostics.Journal(JOURNAL, kind, null, AT,
                List.of(new LedgerDiagnostics.Entry(ENTRY, null, "FEES", "CREDIT", new BigDecimal("0.1100"),
                        "USD")))));
    }

    private static Diagnosis ok(Evidence... evidence) {
        return diagnosis(DiagnosisCode.OK, evidence);
    }

    private static Diagnosis diagnosis(DiagnosisCode code, Evidence... evidence) {
        return new Diagnosis(code, "объяснение", List.of(evidence));
    }

    private static Evidence evidence(Source source, UUID id, String field, String value) {
        return new Evidence(source, id.toString(), field, value);
    }
}
