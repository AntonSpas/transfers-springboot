package io.moneyflow.transfer.config;

import io.moneyflow.transfer.client.AccountClientProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Проверки секрета диагностики, которые останавливают старт. Контекст не нужен. */
class DiagnosticsSettingsTest {

    private static final AccountClientProperties ACCOUNT = new AccountClientProperties("http://localhost:8081",
            "internal-secret", Duration.ofSeconds(2), Duration.ofSeconds(8), 3, Duration.ZERO);

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void blankTokenIsRejected(String token) {
        assertThatThrownBy(() -> new DiagnosticsProperties(token))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DIAGNOSTICS_API_TOKEN");
    }

    @Test
    void tokenEqualToInternalTokenIsRejected() {
        assertThatThrownBy(() -> new DiagnosticsSecurityConfig(new DiagnosticsProperties("internal-secret"), ACCOUNT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("INTERNAL_API_TOKEN")
                .hasMessageNotContaining("internal-secret");
    }

    @Test
    void differentTokenIsAccepted() {
        assertThatCode(() -> new DiagnosticsSecurityConfig(new DiagnosticsProperties("other-secret"), ACCOUNT))
                .doesNotThrowAnyException();
    }

    @Test
    void toStringHidesToken() {
        assertThat(new DiagnosticsProperties("other-secret").toString()).doesNotContain("other-secret");
    }
}
