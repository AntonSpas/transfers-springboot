package io.moneyflow.assistant.diagnosis;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.ollama.api.ThinkOption;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/** Настройки из application.yml доходят до модели: опечатка в имени свойства иначе осталась бы незамеченной. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "OLLAMA_MODEL=test-model")
class OllamaSettingsTest {

    @Autowired
    private ChatModel model;

    @Test
    void modelAndContextAreConfigured() {
        assertThat(model.getOptions()).isInstanceOfSatisfying(OllamaChatOptions.class, options -> {
            assertThat(options.getModel()).isEqualTo("test-model");
            assertThat(options.getNumCtx()).isEqualTo(8192);
            assertThat(options.getTemperature()).isZero();
            assertThat(options.getNumPredict()).isEqualTo(1024);
            assertThat(options.getThinkOption()).isEqualTo(ThinkOption.ThinkBoolean.DISABLED);
        });
    }
}
