package io.moneyflow.account.ledger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Включает планировщик и регистрирует периодический проход {@link LedgerReconciliation} только при
 * {@code app.ledger.reconciliation.enabled=true}. Пауза считается от конца предыдущего прохода, поэтому проходы
 * внутри одного экземпляра не накладываются; первый проход выполняется через один интервал после старта.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "app.ledger.reconciliation", name = "enabled", havingValue = "true", matchIfMissing = true)
public class LedgerReconciliationScheduling implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(LedgerReconciliationScheduling.class);

    private final LedgerReconciliation reconciliation;
    private final ReconciliationProperties properties;

    public LedgerReconciliationScheduling(LedgerReconciliation reconciliation, ReconciliationProperties properties) {
        this.reconciliation = reconciliation;
        this.properties = properties;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new IntervalTask(this::runSafely, properties.interval(), properties.interval()));
    }

    /** Исключение не должно выходить наружу: следующий проход всё равно произойдёт, а сбой уже учтён в метриках. */
    void runSafely() {
        try {
            reconciliation.runOnce();
        } catch (RuntimeException e) {
            log.error("Ledger reconciliation run failed", e);
        }
    }
}
