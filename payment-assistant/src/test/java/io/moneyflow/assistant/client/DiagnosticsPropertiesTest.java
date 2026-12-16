package io.moneyflow.assistant.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Настройки, которые останавливают старт. */
class DiagnosticsPropertiesTest {

    private static final URI URL = URI.create("http://localhost:8082");
    private static final Duration SECOND = Duration.ofSeconds(1);

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void blankTokenIsRejected(String token) {
        assertThatThrownBy(() -> new DiagnosticsProperties(token))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DIAGNOSTICS_API_TOKEN");
    }

    @Test
    void toStringHidesToken() {
        assertThat(new DiagnosticsProperties("secret-value").toString()).doesNotContain("secret-value");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "localhost:8082", "/relative", "ftp://host"})
    void addressMustBeHttpUrl(String url) {
        assertThatThrownBy(() -> new ServicesProperties(URI.create(url), URL, URL, SECOND, SECOND))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("transfer-url");
    }

    @Test
    void timeoutsMustBePositive() {
        assertThatThrownBy(() -> new ServicesProperties(URL, URL, URL, Duration.ZERO, SECOND))
                .hasMessageContaining("connect-timeout");
        assertThatThrownBy(() -> new ServicesProperties(URL, URL, URL, SECOND, null))
                .hasMessageContaining("read-timeout");
    }
}
