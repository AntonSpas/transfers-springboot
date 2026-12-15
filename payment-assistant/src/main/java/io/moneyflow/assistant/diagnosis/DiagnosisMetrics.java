package io.moneyflow.assistant.diagnosis;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Метрики разборов. {@code outcome} — код диагноза (в том числе UNVERIFIED) или причина, по которой диагноза нет.
 * Число разборов по исходам даёт счётчик таймера.
 */
@Component
class DiagnosisMetrics {

    static final String DURATION = "assistant.diagnosis.duration";
    static final String TOOL_CALLS = "assistant.diagnosis.tool.calls";

    private final MeterRegistry registry;
    private final DistributionSummary toolCalls;

    DiagnosisMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.toolCalls = DistributionSummary.builder(TOOL_CALLS)
                .description("Вызовы инструментов моделью за один разбор, обе попытки вместе")
                .register(registry);
    }

    void finished(String outcome, Duration duration) {
        Timer.builder(DURATION)
                .description("Длительность разбора")
                .tag("outcome", outcome)
                .register(registry)
                .record(duration);
    }

    void toolCalls(int count) {
        toolCalls.record(count);
    }
}
