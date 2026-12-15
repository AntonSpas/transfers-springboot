package io.moneyflow.assistant.diagnosis;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param maxToolCalls  сколько вызовов инструментов модель может сделать за одну попытку разбора
 * @param timeout       сколько длится весь разбор, от запроса перевода до ответа модели
 * @param promptVersion версия промпта: файл {@code prompts/diagnose-<версия>.st}
 */
@ConfigurationProperties("app.diagnosis")
public record DiagnosisProperties(@DefaultValue("6") int maxToolCalls, @DefaultValue("180s") Duration timeout,
                                  @DefaultValue("v1") String promptVersion) {

    public DiagnosisProperties {
        if (maxToolCalls < 1) {
            throw new IllegalArgumentException("app.diagnosis.max-tool-calls должен быть не меньше 1");
        }
        if (timeout == null || !timeout.isPositive()) {
            throw new IllegalArgumentException("app.diagnosis.timeout должен быть положительным");
        }
        // Версия попадает в путь к файлу, поэтому только буквы и цифры
        if (promptVersion == null || !promptVersion.matches("[a-z0-9]{1,16}")) {
            throw new IllegalArgumentException(
                    "app.diagnosis.prompt-version: допустимы строчные латинские буквы и цифры, например v2");
        }
    }
}
