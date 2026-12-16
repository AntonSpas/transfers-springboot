package io.moneyflow.assistant.diagnosis;

import io.moneyflow.assistant.client.LedgerDiagnostics;
import io.moneyflow.assistant.client.NotificationDiagnostics;
import io.moneyflow.assistant.client.TransferDiagnostics;
import io.moneyflow.assistant.tools.DiagnosticsTools;
import io.moneyflow.assistant.tools.EventNotifications;
import io.moneyflow.assistant.tools.ToolException;
import io.moneyflow.assistant.tools.ToolSpecs;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Инструменты модели в рамках одного разбора. Перевод она получает от Java, поэтому инструментов два.
 * <p>
 * Доступны только данные разбираемого перевода: в модель попадают тексты из данных (lastError), и такой текст
 * не должен уговорить её читать чужие переводы. Повторный запрос отдаёт то, что получено в первый раз, чтобы
 * проверка ответа сверялась с тем же, что видела модель.
 */
public class RunTools {

    private final DiagnosisRun run;
    private final DiagnosticsTools tools;
    private final JsonMapper jsonMapper;

    RunTools(DiagnosisRun run, DiagnosticsTools tools, JsonMapper jsonMapper) {
        this.run = run;
        this.tools = tools;
        this.jsonMapper = jsonMapper;
    }

    @Tool(name = ToolSpecs.LEDGER, description = ToolSpecs.LEDGER_DESCRIPTION)
    public String getLedgerEntries(@ToolParam(description = "UUID разбираемого перевода") String transferId) {
        run.countToolCall();
        UUID id = run.transfer().id();
        if (!matches(id, transferId)) {
            return "В этом разборе доступен только перевод " + id + ".";
        }
        Optional<LedgerDiagnostics> known = run.ledger();
        if (known.isPresent()) {
            return json(known.get());
        }
        try {
            LedgerDiagnostics received = tools.ledgerEntries(id.toString());
            run.ledgerReceived(received);
            return json(received);
        } catch (ToolException e) {
            run.ledgerUnavailable();
            return e.getMessage();
        }
    }

    @Tool(name = ToolSpecs.NOTIFICATIONS, description = ToolSpecs.NOTIFICATIONS_DESCRIPTION)
    public String getNotifications(@ToolParam(description = "UUID события разбираемого перевода") String sourceEventId) {
        run.countToolCall();
        List<UUID> events = run.transfer().events().stream().map(TransferDiagnostics.Event::id).toList();
        Optional<UUID> event = events.stream().filter(id -> matches(id, sourceEventId)).findFirst();
        if (event.isEmpty()) {
            return events.isEmpty()
                    ? "У разбираемого перевода нет событий, уведомления запрашивать не по чему."
                    : "sourceEventId должен быть одним из events[].id разбираемого перевода: "
                            + events.stream().map(UUID::toString).collect(Collectors.joining(", ")) + ".";
        }
        UUID id = event.get();
        Optional<List<NotificationDiagnostics>> known = run.notifications(id);
        if (known.isPresent()) {
            return json(new EventNotifications(id, known.get()));
        }
        try {
            EventNotifications received = tools.notifications(id.toString());
            run.notificationsReceived(id, received.notifications());
            return json(received);
        } catch (ToolException e) {
            run.notificationsUnavailable(id);
            return e.getMessage();
        }
    }

    private static boolean matches(UUID expected, String argument) {
        return argument != null && expected.toString().equalsIgnoreCase(argument.strip());
    }

    private String json(Object value) {
        return jsonMapper.writeValueAsString(value);
    }
}
