package io.moneyflow.assistant.eval;

import io.micrometer.core.instrument.MeterRegistry;
import io.moneyflow.assistant.client.DiagnosticsException.Reason;
import io.moneyflow.assistant.client.DiagnosticsException.Service;
import io.moneyflow.assistant.client.LedgerDiagnosticsClient;
import io.moneyflow.assistant.client.NotificationDiagnosticsClient;
import io.moneyflow.assistant.client.TransferDiagnosticsClient;
import io.moneyflow.assistant.diagnosis.Diagnosis;
import io.moneyflow.assistant.diagnosis.DiagnosisException;
import io.moneyflow.assistant.diagnosis.DiagnosisService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static io.moneyflow.assistant.client.DiagnosticsFailures.failure;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Оценка агента на настоящей модели (Ollama). Сервисы ядра заменены наборами из {@code src/test/resources/eval}.
 * По умолчанию не запускается: нужен профиль {@code eval}, см. README. Верность кодов тест не утверждает, он только
 * измеряет и пишет отчёт в {@code target/eval-report.md}.
 */
@Tag("eval")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class DiagnosisEvalTest {

    @MockitoBean
    private TransferDiagnosticsClient transfers;
    @MockitoBean
    private LedgerDiagnosticsClient ledger;
    @MockitoBean
    private NotificationDiagnosticsClient notifications;

    @Autowired
    private DiagnosisService service;
    @Autowired
    private MeterRegistry meters;
    @Value("${spring.ai.ollama.chat.model}")
    private String model;
    @Value("${spring.ai.ollama.chat.num-ctx}")
    private int context;
    @Value("${app.diagnosis.prompt-version}")
    private String promptVersion;

    @Test
    void measure() throws IOException {
        int repeats = Integer.getInteger("eval.repeats", 3);
        Set<String> only = Set.of(System.getProperty("eval.cases", "").split(","));
        EvalReport report = new EvalReport(model + ", промпт " + promptVersion + ", контекст " + context);
        for (EvalCase evalCase : EvalCase.loadAll(Path.of(EvalCase.ROOT))) {
            if (!System.getProperty("eval.cases", "").isBlank() && !only.contains(evalCase.name())) {
                continue;
            }
            stub(evalCase);
            for (int i = 1; i <= repeats; i++) {
                EvalReport.Run run = run(evalCase);
                report.add(run);
                System.out.printf("eval %s #%d: ожидалось %s, получено %s, вызовов %d, %d с%n", evalCase.name(), i,
                        evalCase.expected(), run.outcome(), run.toolCalls(), run.duration().toSeconds());
            }
        }
        Path file = Path.of("target", "eval-report.md");
        Files.createDirectories(file.getParent());
        Files.writeString(file, report.render());
        System.out.println(report.render());
    }

    private EvalReport.Run run(EvalCase evalCase) {
        double callsBefore = meters.summary("assistant.diagnosis.tool.calls").totalAmount();
        long started = System.nanoTime();
        String outcome;
        try {
            Diagnosis diagnosis = service.diagnose(evalCase.transfer().id());
            outcome = diagnosis.code().name();
        } catch (DiagnosisException e) {
            outcome = e.reason().name();
        }
        Duration duration = Duration.ofNanos(System.nanoTime() - started);
        // После таймаута разбор доживает в своём потоке и записывает вызовы инструментов чуть позже
        sleepQuietly(1000);
        int calls = (int) (meters.summary("assistant.diagnosis.tool.calls").totalAmount() - callsBefore);
        return new EvalReport.Run(evalCase.name(), evalCase.expected(), outcome, calls, duration, evalCase.heldOut());
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void stub(EvalCase evalCase) {
        UUID id = evalCase.transfer().id();
        when(transfers.find(id)).thenReturn(evalCase.transfer());
        if (evalCase.ledger() == null) {
            when(ledger.find(id)).thenThrow(failure(Service.ACCOUNT, Reason.UNAVAILABLE));
        } else {
            when(ledger.find(id)).thenReturn(evalCase.ledger());
        }
        if (evalCase.notifications() == null) {
            when(notifications.findBySourceEvent(any(UUID.class)))
                    .thenThrow(failure(Service.NOTIFICATION, Reason.UNAVAILABLE));
        } else {
            when(notifications.findBySourceEvent(any(UUID.class))).thenAnswer(invocation ->
                    evalCase.notifications().getOrDefault(invocation.<UUID>getArgument(0), List.of()));
        }
    }
}
