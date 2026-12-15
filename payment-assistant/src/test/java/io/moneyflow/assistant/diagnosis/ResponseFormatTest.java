package io.moneyflow.assistant.diagnosis;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ResponseFormatTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    private String problem(String text) {
        return ResponseFormat.problem(text, mapper);
    }

    @Test
    void namesTheBrokenPartWithoutRepeatingModelValues() {
        assertThat(problem("всё хорошо")).contains("JSON-объект");
        assertThat(problem("{не json}")).contains("не корректный JSON");
        assertThat(problem("{\"code\":\"СЕКРЕТНЫЙ_КОД\",\"explanation\":\"x\"}"))
                .contains("поле code").doesNotContain("СЕКРЕТНЫЙ_КОД");
        assertThat(problem("{\"code\":\"UNVERIFIED\",\"explanation\":\"x\"}")).contains("поле code");
        assertThat(problem("{\"code\":\"OK\"}")).contains("explanation");
        assertThat(problem("{\"code\":\"OK\",\"explanation\":\"x\",\"evidence\":{}}")).contains("массивом");
        assertThat(problem("{\"code\":\"OK\",\"explanation\":\"x\",\"evidence\":[1]}")).contains("доказательство №1");
        assertThat(problem("{\"code\":\"OK\",\"explanation\":\"x\",\"evidence\":["
                + "{\"source\":\"TRANSFER\",\"id\":\"a\",\"field\":\"f\",\"value\":\"v\"},"
                + "{\"source\":\"EVENT\",\"id\":\"a\",\"field\":\"f\",\"value\":\"v\"}]}"))
                .contains("доказательстве №2", "TRANSFER, LEDGER, NOTIFICATION").doesNotContain("EVENT");
        assertThat(problem("{\"code\":\"OK\",\"explanation\":\"x\",\"evidence\":["
                + "{\"source\":\"LEDGER\",\"id\":{},\"field\":\"f\",\"value\":\"v\"}]}")).contains("поле id");
    }

    @Test
    void fencesAroundJsonAreIgnored() {
        assertThat(problem("```json\n{\"code\":\"FINE\",\"explanation\":\"x\"}\n```")).contains("поле code");
    }
}
