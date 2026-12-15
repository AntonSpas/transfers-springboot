package io.moneyflow.assistant.diagnosis;

import io.moneyflow.assistant.client.LedgerDiagnostics;
import io.moneyflow.assistant.client.NotificationDiagnostics;
import io.moneyflow.assistant.client.TransferDiagnostics;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Проверка ответа модели по данным разбора. Проверяется, что доказательства есть в данных, нужные источники
 * запрошены, а код не противоречит данным: статусу перевода, журналам, событию итогового статуса и статусу
 * уведомления. Для пунктов 1-6 таблицы, которые целиком определяются статусом и журналами, подходящий код
 * известен точно, и другой отклоняется. Пункты 7-14 не вычисляются заново: проверяются только необходимые
 * условия кода (например, EVENT_PARKED требует заполненного parkedAt).
 * <p>
 * Замечания уходят модели при повторе, поэтому написаны для неё. Значения из данных в них не подставляются.
 */
@Component
class AnswerVerifier {

    /** Коды, которые нельзя поставить, не увидев уведомление по событию итогового статуса. */
    private static final Set<DiagnosisCode> NEEDS_NOTIFICATION = EnumSet.of(
            DiagnosisCode.NOTIFICATION_MISSING, DiagnosisCode.NOTIFICATION_FAILED,
            DiagnosisCode.NOTIFICATION_NOT_SENT, DiagnosisCode.TRANSFER_FAILED, DiagnosisCode.OK);

    private static final Map<String, String> FINAL_EVENTS = Map.of(
            "COMPLETED", "TransferCompleted",
            "FAILED", "TransferFailed",
            "REVERSED", "TransferReversed");

    private final JsonMapper jsonMapper;

    AnswerVerifier(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    /** @return замечания; пустой список — ответ прошёл проверку */
    List<String> verify(Diagnosis diagnosis, DiagnosisRun run) {
        List<String> errors = new ArrayList<>();
        DiagnosisCode code = diagnosis.code();
        if (code == DiagnosisCode.UNVERIFIED) {
            errors.add("Кода UNVERIFIED в таблице нет.");
            return errors;
        }
        checkSources(code, run, errors);
        run.ledger().ifPresent(ledger -> checkAgainstTable(code, run, ledger, errors));
        if (diagnosis.evidence().isEmpty() && code != DiagnosisCode.INSUFFICIENT_DATA) {
            errors.add("Нет ни одного доказательства.");
        }
        for (int i = 0; i < diagnosis.evidence().size(); i++) {
            Evidence evidence = diagnosis.evidence().get(i);
            String problem = check(evidence, run);
            if (problem != null) {
                errors.add("Доказательство №" + (i + 1) + " (" + evidence.source() + "): " + problem);
            }
        }
        return errors;
    }

    private void checkSources(DiagnosisCode code, DiagnosisRun run, List<String> errors) {
        Optional<LedgerDiagnostics> ledger = run.ledger();
        if (ledger.isEmpty()) {
            if (!run.ledgerFailed()) {
                errors.add("Журналы проводок не запрошены: вызови get_ledger_entries.");
            } else if (code != DiagnosisCode.INSUFFICIENT_DATA) {
                errors.add("Журналы проводок получить не удалось, поэтому код может быть только INSUFFICIENT_DATA.");
            }
        } else if (code == DiagnosisCode.PENDING_IN_PROGRESS && hasJournal(ledger.get(), "TRANSFER")) {
            errors.add("Код PENDING_IN_PROGRESS значит, что журнала TRANSFER нет, а он есть.");
        } else if (code == DiagnosisCode.REVERSED_WITHOUT_JOURNAL && hasJournal(ledger.get(), "REVERSAL")) {
            errors.add("Код REVERSED_WITHOUT_JOURNAL значит, что журнала REVERSAL нет, а он есть.");
        }
        if (NEEDS_NOTIFICATION.contains(code)) {
            checkNotifications(code, run, errors);
        }
    }

    private static boolean hasJournal(LedgerDiagnostics ledger, String kind) {
        return ledger.journals().stream().anyMatch(journal -> journal.kind().equals(kind));
    }

    private void checkNotifications(DiagnosisCode code, DiagnosisRun run, List<String> errors) {
        String type = FINAL_EVENTS.get(run.transfer().status());
        List<UUID> events = run.transfer().events().stream()
                .filter(event -> event.type().equals(type))
                .map(TransferDiagnostics.Event::id)
                .toList();
        if (events.isEmpty()) {
            errors.add("У перевода нет события итогового статуса, код " + code + " не подходит.");
            return;
        }
        boolean sent = run.transfer().events().stream()
                .anyMatch(event -> events.contains(event.id()) && event.publishedAt() != null
                        && event.parkedAt() == null);
        if (!sent) {
            errors.add("Событие итогового статуса не отправлено (не опубликовано или отложено), поэтому код "
                    + code + " не подходит: уведомление в таком случае не проверяется.");
            return;
        }
        List<List<NotificationDiagnostics>> answers = events.stream()
                .flatMap(id -> run.notifications(id).stream())
                .toList();
        if (answers.isEmpty()) {
            errors.add(events.stream().anyMatch(run::notificationsFailed)
                    ? "Уведомление получить не удалось, поэтому код " + code + " не подходит: нужен INSUFFICIENT_DATA."
                    : "Уведомление не запрошено: вызови get_notifications с id " + events.getFirst() + ".");
        } else if (code == DiagnosisCode.NOTIFICATION_MISSING
                && answers.stream().anyMatch(list -> !list.isEmpty())) {
            errors.add("Код NOTIFICATION_MISSING значит, что уведомления по событию нет, а оно есть.");
        } else {
            checkNotificationStatus(code, answers.stream().flatMap(List::stream).toList(), errors);
        }
    }

    private static void checkNotificationStatus(DiagnosisCode code, List<NotificationDiagnostics> found,
                                                List<String> errors) {
        if (code == DiagnosisCode.NOTIFICATION_MISSING) {
            return;
        }
        if (found.isEmpty()) {
            errors.add("Уведомления по событию нет, поэтому код " + code + " не подходит.");
            return;
        }
        boolean failed = found.stream().anyMatch(n -> "FAILED".equals(n.status()));
        boolean pending = found.stream().anyMatch(n -> "NEW".equals(n.status()) || "SENDING".equals(n.status()));
        boolean allSent = found.stream().allMatch(n -> "SENT".equals(n.status()));
        switch (code) {
            case NOTIFICATION_FAILED -> {
                if (!failed) {
                    errors.add("Код NOTIFICATION_FAILED требует уведомления в статусе FAILED, такого нет.");
                }
            }
            case NOTIFICATION_NOT_SENT -> {
                if (failed || !pending) {
                    errors.add("Код NOTIFICATION_NOT_SENT требует уведомления в статусе NEW или SENDING "
                            + "и ни одного FAILED.");
                }
            }
            default -> {
                if (!allSent) {
                    errors.add("Код " + code + " требует, чтобы уведомление было отправлено (SENT).");
                }
            }
        }
    }

    private static final Set<DiagnosisCode> EVENT_AND_NOTIFICATION = EnumSet.of(
            DiagnosisCode.EVENT_PARKED, DiagnosisCode.EVENT_NOT_PUBLISHED, DiagnosisCode.NOTIFICATION_MISSING,
            DiagnosisCode.NOTIFICATION_FAILED, DiagnosisCode.NOTIFICATION_NOT_SENT, DiagnosisCode.TRANSFER_FAILED,
            DiagnosisCode.OK);

    /** Коды, которые вообще бывают при каждом статусе перевода. Неизвестный статус не ограничивается. */
    private static Set<DiagnosisCode> allowedFor(String status) {
        Set<DiagnosisCode> allowed = EnumSet.of(DiagnosisCode.INSUFFICIENT_DATA);
        switch (status) {
            case "PENDING" -> allowed.addAll(EnumSet.of(DiagnosisCode.MONEY_MOVED_STATUS_PENDING,
                    DiagnosisCode.PENDING_RETRY_EXHAUSTED, DiagnosisCode.PENDING_IN_PROGRESS));
            case "COMPLETED" -> {
                allowed.addAll(EVENT_AND_NOTIFICATION);
                allowed.remove(DiagnosisCode.TRANSFER_FAILED);
                allowed.add(DiagnosisCode.REVERSAL_DONE_STATUS_COMPLETED);
                allowed.add(DiagnosisCode.FEE_MISMATCH);
            }
            case "REVERSED" -> {
                allowed.addAll(EVENT_AND_NOTIFICATION);
                allowed.remove(DiagnosisCode.TRANSFER_FAILED);
                allowed.add(DiagnosisCode.REVERSED_WITHOUT_JOURNAL);
                allowed.add(DiagnosisCode.FEE_MISMATCH);
            }
            case "FAILED" -> {
                allowed.addAll(EVENT_AND_NOTIFICATION);
                allowed.remove(DiagnosisCode.OK);
            }
            default -> {
                return EnumSet.complementOf(EnumSet.of(DiagnosisCode.UNVERIFIED));
            }
        }
        return allowed;
    }

    private void checkAgainstTable(DiagnosisCode code, DiagnosisRun run, LedgerDiagnostics ledger,
                                   List<String> errors) {
        TransferDiagnostics transfer = run.transfer();
        if (!allowedFor(transfer.status()).contains(code)) {
            errors.add("Код " + code + " не бывает при таком статусе перевода.");
            return;
        }
        DiagnosisCode forced = fromJournals(transfer, ledger);
        if (forced != null && forced != code) {
            errors.add("По статусу перевода и журналам проводок подходит один из пунктов 1-7 таблицы, и это не код "
                    + code + ". Пройди таблицу заново сверху и проверь каждый пункт по полученным данным.");
        } else if (forced == null && code == DiagnosisCode.FEE_MISMATCH) {
            errors.add("Код FEE_MISMATCH не подходит: комиссия перевода совпадает с записью FEES журнала TRANSFER "
                    + "или проверять её не по чему.");
        }
        checkEventState(code, transfer, errors);
    }

    /**
     * Пункты 1-6 таблицы и третье условие пункта 7: что подходит по статусу и журналам. {@code null}, если по ним
     * подходит более поздний пункт. Журналы здесь уже получены.
     */
    private static DiagnosisCode fromJournals(TransferDiagnostics transfer, LedgerDiagnostics ledger) {
        boolean hasTransfer = hasJournal(ledger, "TRANSFER");
        boolean hasReversal = hasJournal(ledger, "REVERSAL");
        switch (transfer.status()) {
            case "PENDING" -> {
                if (hasTransfer) {
                    return DiagnosisCode.MONEY_MOVED_STATUS_PENDING;
                }
                return transfer.retryExhaustedAt() != null
                        ? DiagnosisCode.PENDING_RETRY_EXHAUSTED : DiagnosisCode.PENDING_IN_PROGRESS;
            }
            case "COMPLETED" -> {
                if (hasReversal) {
                    return DiagnosisCode.REVERSAL_DONE_STATUS_COMPLETED;
                }
            }
            case "REVERSED" -> {
                if (!hasReversal) {
                    return DiagnosisCode.REVERSED_WITHOUT_JOURNAL;
                }
            }
            default -> {
                return null;
            }
        }
        if (!hasTransfer) {
            return DiagnosisCode.INSUFFICIENT_DATA;
        }
        BigDecimal booked = ledger.journals().stream()
                .filter(journal -> journal.kind().equals("TRANSFER"))
                .flatMap(journal -> journal.entries().stream())
                .filter(entry -> "FEES".equals(entry.systemAccount()))
                .map(LedgerDiagnostics.Entry::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return transfer.fee().compareTo(booked) != 0 ? DiagnosisCode.FEE_MISMATCH : null;
    }

    /** Необходимые условия кодов про событие итогового статуса. */
    private void checkEventState(DiagnosisCode code, TransferDiagnostics transfer, List<String> errors) {
        String type = FINAL_EVENTS.get(transfer.status());
        List<TransferDiagnostics.Event> events = transfer.events().stream()
                .filter(event -> event.type().equals(type)).toList();
        if (code == DiagnosisCode.EVENT_PARKED && events.stream().noneMatch(e -> e.parkedAt() != null)) {
            errors.add("Код EVENT_PARKED требует, чтобы у события итогового статуса parkedAt был заполнен.");
        } else if (code == DiagnosisCode.EVENT_NOT_PUBLISHED && events.stream()
                .noneMatch(e -> e.publishedAt() == null && e.parkedAt() == null)) {
            errors.add("Код EVENT_NOT_PUBLISHED требует, чтобы у события итогового статуса publishedAt был пуст "
                    + "и parkedAt тоже пуст (отложенное событие это EVENT_PARKED).");
        } else if ((code == DiagnosisCode.EVENT_PARKED || code == DiagnosisCode.EVENT_NOT_PUBLISHED)
                && events.isEmpty()) {
            errors.add("У перевода нет события итогового статуса, код " + code + " не подходит.");
        }
    }

    /** @return что не так с доказательством, или {@code null} */
    private String check(Evidence evidence, DiagnosisRun run) {
        if (evidence.source() == null || evidence.id() == null || evidence.field() == null) {
            return "нужны source, id и field.";
        }
        Optional<Object> record = find(evidence.source(), evidence.id().strip(), run);
        if (record.isEmpty()) {
            return "среди полученных данных этого источника нет записи с таким id. "
                    + "Нужен id самой записи, в которой лежит поле.";
        }
        JsonNode node = jsonMapper.valueToTree(record.get()).get(evidence.field());
        if (node == null || node.isContainer()) {
            return "у этой записи нет такого поля. Нужно простое имя поля записи, чей id указан, без точек и скобок.";
        }
        return matches(node, evidence.value())
                ? null
                : "значение поля " + evidence.field() + " не совпадает с данными.";
    }

    private Optional<Object> find(Source source, String id, DiagnosisRun run) {
        return switch (source) {
            case TRANSFER -> {
                TransferDiagnostics transfer = run.transfer();
                if (same(transfer.id(), id)) {
                    yield Optional.of(transfer);
                }
                yield transfer.events().stream()
                        .filter(event -> same(event.id(), id))
                        .<Object>map(event -> event)
                        .findFirst();
            }
            case LEDGER -> run.ledger().stream()
                    .flatMap(ledger -> ledger.journals().stream())
                    .<Object>mapMulti((journal, records) -> {
                        if (same(journal.id(), id)) {
                            records.accept(journal);
                        }
                        journal.entries().stream().filter(entry -> same(entry.id(), id)).forEach(records);
                    })
                    .findFirst();
            case NOTIFICATION -> run.transfer().events().stream()
                    .flatMap(event -> run.notifications(event.id()).stream())
                    .flatMap(List::stream)
                    .filter(notification -> same(notification.id(), id))
                    .<Object>map(notification -> notification)
                    .findFirst();
        };
    }

    private static boolean same(UUID id, String text) {
        return id.toString().equalsIgnoreCase(text);
    }

    /** Числа сравниваются как числа (0.11 и 0.1100 равны), остальное — как строки. */
    private static boolean matches(JsonNode actual, String claimed) {
        if (actual.isNull()) {
            return claimed == null || claimed.equals("null");
        }
        if (claimed == null) {
            return false;
        }
        if (actual.isNumber()) {
            try {
                return actual.decimalValue().compareTo(new BigDecimal(claimed.strip())) == 0;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return actual.asString().equals(claimed);
    }
}
