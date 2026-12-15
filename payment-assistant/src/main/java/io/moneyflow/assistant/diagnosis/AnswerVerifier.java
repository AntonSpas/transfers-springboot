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
 * Проверка ответа модели по данным разбора. Код диагноза заново не вычисляется: проверяется, что доказательства
 * есть в данных, нужные источники запрошены, а там, где код утверждает отсутствие записи, её действительно нет.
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
