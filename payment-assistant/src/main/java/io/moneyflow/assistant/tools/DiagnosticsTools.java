package io.moneyflow.assistant.tools;

import io.moneyflow.assistant.client.DiagnosticsException;
import io.moneyflow.assistant.client.LedgerDiagnostics;
import io.moneyflow.assistant.client.LedgerDiagnosticsClient;
import io.moneyflow.assistant.client.NotificationDiagnosticsClient;
import io.moneyflow.assistant.client.TransferDiagnostics;
import io.moneyflow.assistant.client.TransferDiagnosticsClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Три инструмента чтения без привязки к протоколу: проверка идентификатора, вызов сервиса и понятный отказ.
 * Аргументы приходят строками от модели, доверять им нельзя.
 */
@Component
public class DiagnosticsTools {

    private static final Logger log = LoggerFactory.getLogger(DiagnosticsTools.class);

    /** {@link UUID#fromString} принимает и «1-1-1-1-1», поэтому формат проверяется отдельно. */
    private static final Pattern UUID_FORMAT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final TransferDiagnosticsClient transfers;
    private final LedgerDiagnosticsClient ledger;
    private final NotificationDiagnosticsClient notifications;

    public DiagnosticsTools(TransferDiagnosticsClient transfers, LedgerDiagnosticsClient ledger,
                            NotificationDiagnosticsClient notifications) {
        this.transfers = transfers;
        this.ledger = ledger;
        this.notifications = notifications;
    }

    /** @throws ToolException неверный идентификатор, перевода нет или сервис не ответил */
    public TransferDiagnostics transferDiagnostics(String transferId) {
        return call("transferId", transferId, transfers::find);
    }

    /** @throws ToolException неверный идентификатор или сервис не ответил */
    public LedgerDiagnostics ledgerEntries(String transferId) {
        return call("transferId", transferId, ledger::find);
    }

    /** @throws ToolException неверный идентификатор или сервис не ответил */
    public EventNotifications notifications(String sourceEventId) {
        return call("sourceEventId", sourceEventId,
                id -> new EventNotifications(id, notifications.findBySourceEvent(id)));
    }

    private static <T> T call(String argument, String value, Function<UUID, T> request) {
        UUID id = parse(argument, value);
        try {
            return request.apply(id);
        } catch (DiagnosticsException e) {
            if (e.reason() != DiagnosticsException.Reason.NOT_FOUND) {
                log.warn("Диагностика не получена: {}", e.getMessage());
            }
            throw new ToolException(explain(e), e);
        }
    }

    private static UUID parse(String argument, String value) {
        String trimmed = value == null ? "" : value.strip();
        if (!UUID_FORMAT.matcher(trimmed).matches()) {
            // Присланное значение в ответ не возвращается: это произвольный текст
            throw new ToolException("Неверный " + argument
                    + ": нужен UUID вида 123e4567-e89b-12d3-a456-426614174000.", null);
        }
        return UUID.fromString(trimmed);
    }

    private static String explain(DiagnosticsException e) {
        String service = e.service().title();
        return switch (e.reason()) {
            case NOT_FOUND -> "Перевода с таким transferId не существует (ответ " + service + ").";
            case UNAUTHORIZED -> service + " отклонил секрет диагностики. Это ошибка настройки ассистента, "
                    + "повторный вызов не поможет. Данных нет, отсутствие записей из этого не следует.";
            case UNAVAILABLE -> "Данные " + service + " получить не удалось: сервис недоступен или ответил ошибкой. "
                    + "Отсутствие записей из этого не следует.";
        };
    }
}
