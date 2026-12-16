package io.moneyflow.assistant.diagnosis;

import io.moneyflow.assistant.client.DiagnosticsException.Reason;
import io.moneyflow.assistant.client.DiagnosticsException.Service;
import io.moneyflow.assistant.client.LedgerDiagnostics;
import io.moneyflow.assistant.client.LedgerDiagnosticsClient;
import io.moneyflow.assistant.client.NotificationDiagnosticsClient;
import io.moneyflow.assistant.client.TransferDiagnostics;
import io.moneyflow.assistant.client.TransferDiagnosticsClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallLimitExceededException;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static io.moneyflow.assistant.client.DiagnosticsFailures.failure;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Вызовы идут через настоящий {@link ToolCallingManager} Spring AI, как от модели: имя инструмента и аргументы
 * строкой JSON. Самой модели нет.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "app.diagnosis.max-tool-calls=3")
class RunToolsTest {

    private static final UUID TRANSFER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID EVENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID FOREIGN = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    @MockitoBean
    private TransferDiagnosticsClient transfers;
    @MockitoBean
    private LedgerDiagnosticsClient ledger;
    @MockitoBean
    private NotificationDiagnosticsClient notifications;

    @Autowired
    private RunToolsFactory factory;
    @Autowired
    private ToolCallingManager manager;

    private DiagnosisRun run;
    private ToolCallback[] callbacks;

    @BeforeEach
    void start() {
        run = new DiagnosisRun(new TransferDiagnostics(TRANSFER, "COMPLETED", null, BigDecimal.TEN, BigDecimal.ZERO,
                "USD", null, null, AT, AT, null, 0, null, null,
                List.of(new TransferDiagnostics.Event(EVENT, "TransferCompleted", AT, AT, 0, null, null))));
        callbacks = factory.forRun(run);
    }

    @Test
    void modelGetsOnlyLedgerAndNotifications() {
        assertThat(Arrays.stream(callbacks).map(callback -> callback.getToolDefinition().name()))
                .containsExactlyInAnyOrder("get_ledger_entries", "get_notifications");
        assertThat(Arrays.stream(callbacks).map(callback -> callback.getToolDefinition().inputSchema()))
                .anySatisfy(schema -> assertThat(schema).contains("transferId"))
                .anySatisfy(schema -> assertThat(schema).contains("sourceEventId"));
    }

    @Test
    void recordsWhatWasReceived() {
        when(ledger.find(TRANSFER)).thenReturn(new LedgerDiagnostics(TRANSFER, List.of()));
        when(notifications.findBySourceEvent(EVENT)).thenReturn(List.of());
        assertThat(run.ledger()).isEmpty();
        assertThat(run.notifications(EVENT)).isEmpty();

        List<String> answers = answers(execute(history(), ledgerCall(TRANSFER), notificationsCall(EVENT)));

        assertThat(answers.get(0)).contains("\"journals\":[]", TRANSFER.toString());
        assertThat(answers.get(1)).contains("\"notifications\":[]", EVENT.toString());
        assertThat(run.ledger()).isPresent();
        assertThat(run.notifications(EVENT)).hasValueSatisfying(list -> assertThat(list).isEmpty());
        assertThat(run.toolCalls()).isEqualTo(2);
    }

    @Test
    void repeatedCallReturnsFirstSnapshot() {
        when(ledger.find(TRANSFER)).thenReturn(new LedgerDiagnostics(TRANSFER, List.of()));

        List<String> answers = answers(execute(history(), ledgerCall(TRANSFER), ledgerCall(TRANSFER)));

        assertThat(answers.get(1)).isEqualTo(answers.get(0));
        verify(ledger, times(1)).find(TRANSFER);
        assertThat(run.toolCalls()).isEqualTo(2);
    }

    @Test
    void onlyThisTransferIsAvailable() {
        List<String> answers = answers(execute(history(), ledgerCall(FOREIGN), notificationsCall(FOREIGN),
                call("get_ledger_entries", "{}")));

        assertThat(answers.get(0)).contains("только перевод " + TRANSFER);
        assertThat(answers.get(1)).contains("events[].id", EVENT.toString()).doesNotContain(FOREIGN.toString());
        assertThat(answers.get(2)).contains("только перевод " + TRANSFER);
        verifyNoInteractions(transfers, ledger, notifications);
        assertThat(run.toolCalls()).isEqualTo(3);
        assertThat(run.ledger()).isEmpty();
        assertThat(run.ledgerFailed()).isFalse();
    }

    @Test
    void unavailableServiceIsRemembered() {
        when(ledger.find(TRANSFER))
                .thenThrow(failure(Service.ACCOUNT, Reason.UNAVAILABLE))
                .thenReturn(new LedgerDiagnostics(TRANSFER, List.of()));
        when(notifications.findBySourceEvent(EVENT))
                .thenThrow(failure(Service.NOTIFICATION, Reason.UNAVAILABLE));

        List<String> answers = answers(execute(history(), ledgerCall(TRANSFER), notificationsCall(EVENT)));

        assertThat(answers.get(0)).contains("account-service", "получить не удалось");
        assertThat(run.ledgerFailed()).isTrue();
        assertThat(run.ledger()).isEmpty();
        assertThat(run.notificationsFailed(EVENT)).isTrue();
        assertThat(run.notifications(EVENT)).isEmpty();

        // Повтор удался: отказ снимается
        execute(history(), ledgerCall(TRANSFER));

        assertThat(run.ledgerFailed()).isFalse();
        assertThat(run.ledger()).isPresent();
    }

    @Test
    void callOverTheLimitIsNotExecuted() {
        when(ledger.find(TRANSFER)).thenReturn(new LedgerDiagnostics(TRANSFER, List.of()));

        assertThatThrownBy(() -> execute(history(), ledgerCall(TRANSFER), ledgerCall(TRANSFER),
                ledgerCall(TRANSFER), notificationsCall(EVENT)))
                .isInstanceOf(ToolCallLimitExceededException.class);

        assertThat(run.toolCalls()).isEqualTo(3);
        verifyNoInteractions(notifications);
    }

    @Test
    void limitCountsAllRoundsOfOneAttempt() {
        when(ledger.find(TRANSFER)).thenReturn(new LedgerDiagnostics(TRANSFER, List.of()));
        List<Message> afterFirstRound =
                execute(history(), ledgerCall(TRANSFER), ledgerCall(TRANSFER)).conversationHistory();

        assertThatThrownBy(() -> execute(afterFirstRound, ledgerCall(TRANSFER), ledgerCall(TRANSFER)))
                .isInstanceOf(ToolCallLimitExceededException.class);

        assertThat(run.toolCalls()).isEqualTo(3);
    }

    private ToolExecutionResult execute(List<Message> history, AssistantMessage.ToolCall... calls) {
        Prompt prompt = new Prompt(history, ToolCallingChatOptions.builder().toolCallbacks(callbacks).build());
        ChatResponse response = new ChatResponse(List.of(new Generation(
                AssistantMessage.builder().content("").toolCalls(List.of(calls)).build())));
        return manager.executeToolCalls(prompt, response);
    }

    private static List<Message> history() {
        return List.of(new UserMessage("что с переводом"));
    }

    private static List<String> answers(ToolExecutionResult result) {
        return Stream.of(result.conversationHistory().getLast())
                .map(ToolResponseMessage.class::cast)
                .flatMap(message -> message.getResponses().stream())
                .map(ToolResponseMessage.ToolResponse::responseData)
                .toList();
    }

    private static AssistantMessage.ToolCall ledgerCall(UUID transferId) {
        return call("get_ledger_entries", "{\"transferId\":\"" + transferId + "\"}");
    }

    private static AssistantMessage.ToolCall notificationsCall(UUID eventId) {
        return call("get_notifications", "{\"sourceEventId\":\"" + eventId + "\"}");
    }

    private static AssistantMessage.ToolCall call(String name, String arguments) {
        return new AssistantMessage.ToolCall(UUID.randomUUID().toString(), "function", name, arguments);
    }
}
