package io.moneyflow.assistant.diagnosis;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiagnosisPropertiesTest {

    @Test
    void limitMustBePositive() {
        assertThatThrownBy(() -> new DiagnosisProperties(0, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-tool-calls");
    }

    @Test
    void timeoutMustBePositive() {
        assertThatThrownBy(() -> new DiagnosisProperties(1, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timeout");
    }
}
