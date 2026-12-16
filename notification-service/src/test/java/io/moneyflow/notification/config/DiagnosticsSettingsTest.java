package io.moneyflow.notification.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

/** Проверки секрета диагностики, которые останавливают старт. */
class DiagnosticsSettingsTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(InternalApiConfig.class)
            .withBean(ObjectMapper.class)
            .withBean(Clock.class, Clock::systemUTC)
            .withPropertyValues("app.internal.api-token=internal-secret");

    @Test
    void differentTokenIsAccepted() {
        runner.withPropertyValues("app.diagnostics.api-token=other-secret")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void missingOrBlankTokenStopsStartup() {
        runner.run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("app.diagnostics.api-token=").run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("app.diagnostics.api-token=   ").run(context -> assertThat(context).hasFailed());
    }

    @Test
    void tokenEqualToInternalTokenStopsStartup() {
        runner.withPropertyValues("app.diagnostics.api-token=internal-secret")
                .run(context -> assertThat(context).getFailure()
                        .rootCause()
                        .hasMessageContaining("INTERNAL_API_TOKEN")
                        .hasMessageNotContaining("internal-secret"));
    }

    @Test
    void toStringHidesToken() {
        assertThat(new DiagnosticsProperties("other-secret").toString()).doesNotContain("other-secret");
    }
}
