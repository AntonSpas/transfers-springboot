package io.moneyflow.account.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Включает планировщик и регистрирует периодический проход {@link RefreshTokenCleaner} только при
 * {@code app.refresh-token.cleanup.enabled=true}. Пауза считается от конца предыдущего прохода.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "app.refresh-token.cleanup", name = "enabled", havingValue = "true",
        matchIfMissing = true)
public class RefreshTokenCleanupScheduling implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenCleanupScheduling.class);

    private final RefreshTokenCleaner cleaner;
    private final RefreshTokenCleanupProperties properties;

    public RefreshTokenCleanupScheduling(RefreshTokenCleaner cleaner, RefreshTokenCleanupProperties properties) {
        this.cleaner = cleaner;
        this.properties = properties;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new IntervalTask(this::runSafely, properties.interval(), properties.interval()));
    }

    /** Исключение не должно выходить наружу: следующий проход всё равно произойдёт, причина попадёт в лог. */
    void runSafely() {
        try {
            cleaner.runOnce();
        } catch (RuntimeException e) {
            log.error("Refresh token cleanup run failed", e);
        }
    }
}
