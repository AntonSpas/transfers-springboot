package io.moneyflow.assistant.diagnosis;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiagnosisPropertiesTest {

    @Test
    void limitMustBePositive() {
        assertThatThrownBy(() -> new DiagnosisProperties(0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-tool-calls");
    }
}
