package io.moneyflow.account.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class ReconciliationPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ReconciliationConfig.class);

    @Test
    void defaultsAreApplied() {
        runner.run(context -> {
            ReconciliationProperties p = context.getBean(ReconciliationProperties.class);
            assertThat(p.enabled()).isTrue();
            assertThat(p.interval()).isEqualTo(Duration.ofMinutes(5));
        });
    }

    @Test
    void valuesAreBoundFromProperties() {
        runner.withPropertyValues("app.ledger.reconciliation.enabled=false", "app.ledger.reconciliation.interval=30s")
                .run(context -> {
                    ReconciliationProperties p = context.getBean(ReconciliationProperties.class);
                    assertThat(p.enabled()).isFalse();
                    assertThat(p.interval()).isEqualTo(Duration.ofSeconds(30));
                });
    }

    @Test
    void nonPositiveIntervalStopsStartupWithClearMessage() {
        for (String value : new String[]{"0s", "-1m"}) {
            runner.withPropertyValues("app.ledger.reconciliation.interval=" + value).run(context -> {
                assertThat(context).hasFailed();
                Throwable root = context.getStartupFailure();
                while (root.getCause() != null) {
                    root = root.getCause();
                }
                assertThat(root).hasMessageContaining("app.ledger.reconciliation.interval");
            });
        }
    }

    @Test
    void invalidValueFailsEvenWhenDisabled() {
        runner.withPropertyValues("app.ledger.reconciliation.enabled=false", "app.ledger.reconciliation.interval=0s")
                .run(context -> assertThat(context).hasFailed());
    }
}
