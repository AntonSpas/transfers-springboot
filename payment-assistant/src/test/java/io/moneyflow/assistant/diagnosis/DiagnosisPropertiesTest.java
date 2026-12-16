package io.moneyflow.assistant.diagnosis;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiagnosisPropertiesTest {

    @Test
    void limitMustBePositive() {
        assertThatThrownBy(() -> new DiagnosisProperties(0, Duration.ofSeconds(1), "v1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-tool-calls");
    }

    @Test
    void promptVersionIsAFileNamePart() {
        for (String bad : new String[]{"", "../v1", "V1", "v1.st", "a b"}) {
            assertThatThrownBy(() -> new DiagnosisProperties(1, Duration.ofSeconds(1), bad))
                    .as(bad).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("prompt-version");
        }
    }

    @Test
    void timeoutMustBePositive() {
        assertThatThrownBy(() -> new DiagnosisProperties(1, Duration.ZERO, "v1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timeout");
    }
}
