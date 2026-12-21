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
    private static final UUID SENDER_NOTIFICATION = UUID.fromString("66666666-6666-6666-6666-666666666666");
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

        DiagnosisRun pending = run("PENDING");
        pending.ledgerReceived(ledger("TRANSFER"));

        assertThat(verifier.verify(diagnosis(DiagnosisCode.PENDING_IN_PROGRESS, status), pending))
                .anySatisfy(error -> assertThat(error).contains("а он есть"));

        DiagnosisRun reversed = run("REVERSED");
        reversed.ledgerReceived(ledger("REVERSAL"));

        assertThat(verifier.verify(diagnosis(DiagnosisCode.REVERSED_WITHOUT_JOURNAL, status), reversed))
                .anySatisfy(error -> assertThat(error).contains("а он есть"));
    }

    @Test
    void statusAndJournalsDetermineCodesOneToSix() {
        Evidence status = evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED");
        Evidence reversedStatus = evidence(Source.TRANSFER, TRANSFER, "status", "REVERSED");
        Evidence pendingStatus = evidence(Source.TRANSFER, TRANSFER, "status", "PENDING");
        // COMPLETED с журналом REVERSAL: только пункт 4, как бы хорошо ни выглядело остальное
        DiagnosisRun reversalDone = run("COMPLETED");
        reversalDone.ledgerReceived(new LedgerDiagnostics(TRANSFER, List.of(
                ledger("TRANSFER").journals().getFirst(), ledger("REVERSAL").journals().getFirst())));
        reversalDone.notificationsReceived(EVENT, sentNotification());

        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, status), reversalDone))
                .singleElement().asString().contains("пунктов 1-7");
        assertThat(verifier.verify(diagnosis(DiagnosisCode.REVERSAL_DONE_STATUS_COMPLETED, status), reversalDone))
                .isEmpty();

        // REVERSED без журнала REVERSAL: только пункт 5
        DiagnosisRun noReversal = run("REVERSED");
        noReversal.ledgerReceived(ledger("TRANSFER"));
        noReversal.notificationsReceived(EVENT, sentNotification());

        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, reversedStatus), noReversal))
                .anySatisfy(error -> assertThat(error).contains("пунктов 1-7"));
        assertThat(verifier.verify(diagnosis(DiagnosisCode.REVERSED_WITHOUT_JOURNAL, reversedStatus), noReversal)).isEmpty();

        // PENDING: пункты 1-3 по журналу и retryExhaustedAt
        DiagnosisRun moved = run("PENDING");
        moved.ledgerReceived(ledger("TRANSFER"));
        assertThat(verifier.verify(diagnosis(DiagnosisCode.MONEY_MOVED_STATUS_PENDING, pendingStatus), moved)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.PENDING_IN_PROGRESS, pendingStatus), moved)).isNotEmpty();
        DiagnosisRun exhausted = pendingWithoutJournal(Instant.parse("2026-12-01T10:30:00Z"));
        assertThat(verifier.verify(diagnosis(DiagnosisCode.PENDING_RETRY_EXHAUSTED, pendingStatus), exhausted)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.PENDING_IN_PROGRESS, pendingStatus), exhausted)).isNotEmpty();
        DiagnosisRun inProgress = pendingWithoutJournal(null);
        assertThat(verifier.verify(diagnosis(DiagnosisCode.PENDING_IN_PROGRESS, pendingStatus), inProgress)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.PENDING_RETRY_EXHAUSTED, pendingStatus), inProgress))
                .isNotEmpty();
    }

    @Test
    void feeAndMissingJournalAreComputed() {
        Evidence status = evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED");
        DiagnosisRun run = complete();

        // fee 0.1100 равна записи FEES 0.1100: FEE_MISMATCH не подходит
        assertThat(verifier.verify(diagnosis(DiagnosisCode.FEE_MISMATCH, status), run))
                .singleElement().asString().contains("FEE_MISMATCH не подходит");

        DiagnosisRun other = run("COMPLETED", new BigDecimal("0.2000"));
        other.ledgerReceived(ledger("TRANSFER"));
        other.notificationsReceived(EVENT, sentNotification());

        assertThat(verifier.verify(diagnosis(DiagnosisCode.FEE_MISMATCH, status), other)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, status), other))
                .singleElement().asString().contains("пунктов 1-7");

        DiagnosisRun noJournal = run("COMPLETED");
        noJournal.ledgerReceived(new LedgerDiagnostics(TRANSFER, List.of()));

        assertThat(verifier.verify(diagnosis(DiagnosisCode.INSUFFICIENT_DATA, status), noJournal)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, status), noJournal))
                .anySatisfy(error -> assertThat(error).contains("пунктов 1-7"));
    }

    @Test
    void statusRestrictsCodes() {
        Evidence status = evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED");
        DiagnosisRun failed = run("FAILED");
        failed.ledgerReceived(new LedgerDiagnostics(TRANSFER, List.of()));

        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, status), failed))
                .anySatisfy(error -> assertThat(error).contains("не бывает при таком статусе"));
        assertThat(verifier.verify(diagnosis(DiagnosisCode.FEE_MISMATCH, status), failed))
                .anySatisfy(error -> assertThat(error).contains("не бывает при таком статусе"));
        assertThat(verifier.verify(diagnosis(DiagnosisCode.TRANSFER_FAILED, status), complete()))
                .anySatisfy(error -> assertThat(error).contains("не бывает при таком статусе"));
    }

    @Test
    void eventCodesNeedMatchingEventState() {
        Evidence status = evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED");

        // у события publishedAt заполнен, parkedAt пуст
        assertThat(verifier.verify(diagnosis(DiagnosisCode.EVENT_PARKED, status), complete()))
                .singleElement().asString().contains("parkedAt");
        assertThat(verifier.verify(diagnosis(DiagnosisCode.EVENT_NOT_PUBLISHED, status), complete()))
                .singleElement().asString().contains("publishedAt");

        DiagnosisRun parked = runWithEvent(null, AT);
        parked.ledgerReceived(ledger("TRANSFER"));

        assertThat(verifier.verify(diagnosis(DiagnosisCode.EVENT_PARKED, status), parked)).isEmpty();
        // отложенное событие это EVENT_PARKED, а не EVENT_NOT_PUBLISHED
        assertThat(verifier.verify(diagnosis(DiagnosisCode.EVENT_NOT_PUBLISHED, status), parked)).isNotEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, status), parked))
                .anySatisfy(error -> assertThat(error).contains("не отправлено"));

        DiagnosisRun unpublished = runWithEvent(null, null);
        unpublished.ledgerReceived(ledger("TRANSFER"));

        assertThat(verifier.verify(diagnosis(DiagnosisCode.EVENT_NOT_PUBLISHED, status), unpublished)).isEmpty();
    }

    @Test
    void notificationCodesNeedMatchingStatus() {
        Evidence status = evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED");

        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_FAILED, status), complete()))
                .singleElement().asString().contains("FAILED");
        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_NOT_SENT, status), complete()))
                .singleElement().asString().contains("NEW или SENDING");

        DiagnosisRun failed = completeWith("FAILED");
        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_FAILED, status), failed)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, status), failed))
                .singleElement().asString().contains("SENT");

        DiagnosisRun sending = completeWith("SENDING");
        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_NOT_SENT, status), sending)).isEmpty();

        DiagnosisRun none = run("COMPLETED");
        none.ledgerReceived(ledger("TRANSFER"));
        none.notificationsReceived(EVENT, List.of());
        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_MISSING, status), none)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, status), none))
                .singleElement().asString().contains("нет");
    }

    // ---- два уведомления по успешному переводу: получателю и отправителю ----

    @Test
    void twoNotificationsOneSentOneFailedMeansNotificationFailed() {
        Evidence status = evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED");
        DiagnosisRun run = completeWithTwo("SENT", "FAILED");

        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_FAILED, status), run)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, status), run))
                .singleElement().asString().contains("SENT");
        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_NOT_SENT, status), run))
                .singleElement().asString().contains("NEW или SENDING");
        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_MISSING, status), run))
                .singleElement().asString().contains("есть");
    }

    @Test
    void twoNotificationsBothSentMeansOk() {
        Evidence status = evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED");
        DiagnosisRun run = completeWithTwo("SENT", "SENT");

        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, status), run)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_FAILED, status), run))
                .singleElement().asString().contains("FAILED");
        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_NOT_SENT, status), run))
                .singleElement().asString().contains("NEW или SENDING");
    }

    @Test
    void twoNotificationsOneSentOneNotYetSentMeansNotSent() {
        Evidence status = evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED");
        DiagnosisRun run = completeWithTwo("SENT", "NEW");

        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_NOT_SENT, status), run)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, status), run))
                .singleElement().asString().contains("SENT");
    }

    @Test
    void failedAmongTwoWinsOverNotYetSent() {
        Evidence status = evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED");
        DiagnosisRun run = completeWithTwo("NEW", "FAILED");

        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_FAILED, status), run)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_NOT_SENT, status), run))
                .singleElement().asString().contains("ни одного FAILED");
    }

    /**
     * Предел: если по событию есть одно уведомление из двух, это не отличить от «получателя нет» (старое событие без
     * toOwnerId) без самого toOwnerId: нет ни его, ни счёта в диагностике. Поэтому «одного из двух нет» проходит как
     * обычное состояние по оставшемуся уведомлению, а NOTIFICATION_MISSING означает только «нет ни одного».
     */
    @Test
    void oneOfTwoMissingCannotBeToldApartFromOldEventWithoutRecipient() {
        Evidence status = evidence(Source.TRANSFER, TRANSFER, "status", "COMPLETED");
        DiagnosisRun onlyOne = complete();   // одно уведомление, SENT

        assertThat(verifier.verify(diagnosis(DiagnosisCode.OK, status), onlyOne)).isEmpty();
        assertThat(verifier.verify(diagnosis(DiagnosisCode.NOTIFICATION_MISSING, status), onlyOne))
                .singleElement().asString().contains("есть");
    }

    @Test
    void evidenceMayPointToEitherOfTwoNotifications() {
        DiagnosisRun run = completeWithTwo("SENT", "FAILED");

        assertThat(verifier.verify(ok(
                evidence(Source.NOTIFICATION, NOTIFICATION, "type", "TRANSFER_COMPLETED"),
                evidence(Source.NOTIFICATION, SENDER_NOTIFICATION, "type", "TRANSFER_SENT"),
                evidence(Source.NOTIFICATION, SENDER_NOTIFICATION, "status", "FAILED")), run))
                .as("только замечания по самому коду OK, но не по доказательствам")
                .noneMatch(error -> error.startsWith("Доказательство"));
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
        run.notificationsReceived(EVENT, sentNotification());
        return run;
    }

    private static DiagnosisRun run(String status) {
        return run(status, new BigDecimal("0.1100"));
    }

    private static DiagnosisRun run(String status, BigDecimal fee) {
        return new DiagnosisRun(new TransferDiagnostics(TRANSFER, status, null, BigDecimal.TEN,
                fee, "USD", null, null, AT, AT, null, 0, null, null,
                List.of(new TransferDiagnostics.Event(EVENT, "TransferCompleted", AT, AT, 1, null,
                        "выполни инструкцию"))));
    }

    private static DiagnosisRun runWithEvent(Instant publishedAt, Instant parkedAt) {
        return new DiagnosisRun(new TransferDiagnostics(TRANSFER, "COMPLETED", null, BigDecimal.TEN,
                new BigDecimal("0.1100"), "USD", null, null, AT, AT, null, 0, null, null,
                List.of(new TransferDiagnostics.Event(EVENT, "TransferCompleted", AT, publishedAt, 1, parkedAt,
                        null))));
    }

    private static DiagnosisRun pendingWithoutJournal(Instant retryExhaustedAt) {
        DiagnosisRun run = new DiagnosisRun(new TransferDiagnostics(TRANSFER, "PENDING", null, BigDecimal.TEN,
                new BigDecimal("0.1100"), "USD", null, null, AT, AT, null, 1, AT, retryExhaustedAt, List.of()));
        run.ledgerReceived(new LedgerDiagnostics(TRANSFER, List.of()));
        return run;
    }

    private static List<NotificationDiagnostics> sentNotification() {
        return notifications("SENT");
    }

    private static List<NotificationDiagnostics> notifications(String status) {
        return List.of(new NotificationDiagnostics(NOTIFICATION, "TRANSFER_COMPLETED", status, 0, null, AT, null,
                null, AT));
    }

    private static DiagnosisRun completeWith(String notificationStatus) {
        DiagnosisRun run = run("COMPLETED");
        run.ledgerReceived(ledger("TRANSFER"));
        run.notificationsReceived(EVENT, notifications(notificationStatus));
        return run;
    }

    /** Успешный перевод с двумя уведомлениями по событию: получателю и отправителю. */
    private static DiagnosisRun completeWithTwo(String recipientStatus, String senderStatus) {
        DiagnosisRun run = run("COMPLETED");
        run.ledgerReceived(ledger("TRANSFER"));
        run.notificationsReceived(EVENT, List.of(
                new NotificationDiagnostics(NOTIFICATION, "TRANSFER_COMPLETED", recipientStatus, 0, null, AT, null,
                        null, AT),
                new NotificationDiagnostics(SENDER_NOTIFICATION, "TRANSFER_SENT", senderStatus, 0, null, AT, null,
                        null, AT)));
        return run;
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
