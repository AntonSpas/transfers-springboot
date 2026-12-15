package io.moneyflow.assistant.diagnosis;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;

import static org.assertj.core.api.Assertions.assertThat;

class PromptFilesTest {

    @ParameterizedTest
    @ValueSource(strings = {"v1", "v2"})
    void everyPromptListsAllCodesAndNotUnverified(String version) throws IOException {
        String text = new ClassPathResource("prompts/diagnose-" + version + ".st")
                .getContentAsString(StandardCharsets.UTF_8);

        for (DiagnosisCode code : EnumSet.complementOf(EnumSet.of(DiagnosisCode.UNVERIFIED))) {
            assertThat(text).contains(code.name());
        }
        assertThat(text).doesNotContain(DiagnosisCode.UNVERIFIED.name());
    }

    @ParameterizedTest
    @ValueSource(strings = {"v1", "v2"})
    void promptsHaveNoTemplatePlaceholders(String version) throws IOException {
        String text = new ClassPathResource("prompts/diagnose-" + version + ".st")
                .getContentAsString(StandardCharsets.UTF_8);

        // Текст промпта берётся как есть: фигурные скобки StringTemplate не нужны
        assertThat(text).doesNotContain("{");
    }
}
