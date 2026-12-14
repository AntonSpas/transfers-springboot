package io.moneyflow.assistant.diagnosis;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param maxToolCalls сколько вызовов инструментов модель может сделать за одну попытку разбора
 */
@ConfigurationProperties("app.diagnosis")
public record DiagnosisProperties(@DefaultValue("6") int maxToolCalls) {

    public DiagnosisProperties {
        if (maxToolCalls < 1) {
            throw new IllegalArgumentException("app.diagnosis.max-tool-calls должен быть не меньше 1");
        }
    }
}
