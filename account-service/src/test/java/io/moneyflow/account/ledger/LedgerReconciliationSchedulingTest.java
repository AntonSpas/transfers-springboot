package io.moneyflow.account.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LedgerReconciliationSchedulingTest {

    private final LedgerReconciliation reconciliation = mock(LedgerReconciliation.class);
    private final LedgerReconciliationScheduling scheduling = new LedgerReconciliationScheduling(
            reconciliation, new ReconciliationProperties(true, Duration.ofMinutes(2)));

    @Test
    void registersOneFixedDelayTaskWithConfiguredInterval() {
        ScheduledTaskRegistrar registrar = new ScheduledTaskRegistrar();

        scheduling.configureTasks(registrar);

        assertThat(registrar.getFixedDelayTaskList()).hasSize(1);
        IntervalTask task = registrar.getFixedDelayTaskList().get(0);
        assertThat(task.getIntervalDuration()).isEqualTo(Duration.ofMinutes(2));
        assertThat(task.getInitialDelayDuration()).isEqualTo(Duration.ofMinutes(2));
        assertThat(registrar.getFixedRateTaskList()).isEmpty();
        assertThat(registrar.getCronTaskList()).isEmpty();
    }

    @Test
    void registeredTaskRunsTheReconciliation() {
        ScheduledTaskRegistrar registrar = new ScheduledTaskRegistrar();
        scheduling.configureTasks(registrar);

        registrar.getFixedDelayTaskList().get(0).getRunnable().run();

        verify(reconciliation, times(1)).runOnce();
    }

    @Test
    void failureOfOneRunDoesNotEscape() {
        when(reconciliation.runOnce()).thenThrow(new IllegalStateException("db down"));

        assertThatCode(scheduling::runSafely).doesNotThrowAnyException();
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withUserConfiguration(ReconciliationConfig.class, LedgerReconciliationScheduling.class)
                .withBean(LedgerReconciliation.class, () -> reconciliation);
    }

    @Test
    void schedulerIsOnByDefault() {
        runner().run(context -> assertThat(context).hasSingleBean(LedgerReconciliationScheduling.class));
    }

    @Test
    void schedulerIsAbsentWhenDisabledButPropertiesStillBound() {
        runner().withPropertyValues("app.ledger.reconciliation.enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(LedgerReconciliationScheduling.class);
            assertThat(context).hasSingleBean(ReconciliationProperties.class);
        });
    }
}
