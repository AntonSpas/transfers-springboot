package io.moneyflow.assistant.diagnosis;

import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallLimitBehavior;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DiagnosisProperties.class)
public class DiagnosisConfig {

    /**
     * Исполнитель вызовов инструментов с встроенным лимитом Spring AI. THROW, а не ответ с ошибкой: модель,
     * которая не останавливается сама, получала бы отказы до общего таймаута.
     */
    @Bean
    ToolCallingManager toolCallingManager(DiagnosisProperties properties) {
        return DefaultToolCallingManager.builder()
                .maxTotalToolCalls(properties.maxToolCalls())
                .onLimitExceeded(ToolCallLimitBehavior.THROW)
                .build();
    }
}
