package io.moneyflow.assistant.eval;

import io.moneyflow.assistant.client.LedgerDiagnostics;
import io.moneyflow.assistant.client.NotificationDiagnostics;
import io.moneyflow.assistant.client.TransferDiagnostics;
import io.moneyflow.assistant.diagnosis.DiagnosisCode;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Один случай: ответы трёх сервисов и ожидаемый код. Нет файла {@code ledger.json} или {@code notifications.json}
 * значит, что сервис не ответил; пустой журнал или пустой список уведомлений это ответ «записей нет».
 *
 * @param heldOut       отложенный случай: при настройке промпта не использовался (есть файл held-out.txt)
 * @param ledger        {@code null}, если account-service не ответил
 * @param notifications уведомления по id события; {@code null}, если notification-service не ответил
 */
record EvalCase(String name, TransferDiagnostics transfer, LedgerDiagnostics ledger,
                Map<UUID, List<NotificationDiagnostics>> notifications, DiagnosisCode expected,
                String description, boolean heldOut) {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    static final String ROOT = "src/test/resources/eval";

    /** Случаи из каталога, по имени каталога. */
    static List<EvalCase> loadAll(Path root) throws IOException {
        try (Stream<Path> dirs = Files.list(root)) {
            List<Path> sorted = dirs.filter(Files::isDirectory).sorted().toList();
            return sorted.stream().map(EvalCase::loadUnchecked).toList();
        }
    }

    private static EvalCase loadUnchecked(Path dir) {
        try {
            return load(dir);
        } catch (IOException e) {
            throw new IllegalStateException("Случай " + dir.getFileName() + " не прочитан", e);
        }
    }

    static EvalCase load(Path dir) throws IOException {
        TransferDiagnostics transfer = MAPPER.readValue(dir.resolve("transfer.json").toFile(),
                TransferDiagnostics.class);
        Path ledgerFile = dir.resolve("ledger.json");
        LedgerDiagnostics ledger = Files.exists(ledgerFile)
                ? MAPPER.readValue(ledgerFile.toFile(), LedgerDiagnostics.class) : null;
        Path notificationsFile = dir.resolve("notifications.json");
        Map<UUID, List<NotificationDiagnostics>> notifications = Files.exists(notificationsFile)
                ? MAPPER.readValue(notificationsFile.toFile(),
                        new TypeReference<Map<UUID, List<NotificationDiagnostics>>>() { })
                : null;
        Expected expected = MAPPER.readValue(dir.resolve("expected.json").toFile(), Expected.class);
        return new EvalCase(dir.getFileName().toString(), transfer, ledger, notifications, expected.code(),
                expected.description(), Files.exists(dir.resolve("held-out.txt")));
    }

    record Expected(DiagnosisCode code, String description) {
    }
}
