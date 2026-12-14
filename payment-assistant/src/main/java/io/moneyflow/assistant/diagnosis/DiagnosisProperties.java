package io.moneyflow.assistant.diagnosis;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param maxToolCalls сколько вызовов инструментов модель может сделать за одну попытку разбора
 * @param timeout      сколько длится весь разбор, от запроса перевода до ответа модели
 */
@ConfigurationProperties("app.diagnosis")
public record DiagnosisProperties(@DefaultValue("6") int maxToolCalls, @DefaultValue("600s") Duration timeout) {

    public DiagnosisProperties {
        if (maxToolCalls < 1) {
            throw new IllegalArgumentException("app.diagnosis.max-tool-calls должен быть не меньше 1");
        }
        if (timeout == null || !timeout.isPositive()) {
            throw new IllegalArgumentException("app.diagnosis.timeout должен быть положительным");
        }
    }
}
