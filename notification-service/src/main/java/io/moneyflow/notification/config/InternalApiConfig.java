package io.moneyflow.notification.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Защита /internal/**: фильтр с секретами регистрируется только на эти пути, поэтому /actuator/** он не
 * затрагивает. Пути сопоставляет контейнер сервлетов по уже декодированному и нормализованному адресу.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({InternalApiProperties.class, DiagnosticsProperties.class})
public class InternalApiConfig {

    /** По правилам сервлетов шаблон {@code /internal/*} покрывает и все вложенные пути, и сам {@code /internal}. */
    static final String URL_PATTERN = "/internal/*";

    @Bean
    FilterRegistrationBean<InternalApiTokenFilter> internalApiTokenFilter(InternalApiProperties properties,
                                                                          DiagnosticsProperties diagnostics,
                                                                          ObjectMapper objectMapper, Clock clock) {
        // одинаковые секреты свели бы разделение на нет: токен диагностики смог бы запускать повторную отправку
        if (diagnostics.apiToken().equals(properties.apiToken())) {
            throw new IllegalStateException("DIAGNOSTICS_API_TOKEN не должен совпадать с INTERNAL_API_TOKEN");
        }
        FilterRegistrationBean<InternalApiTokenFilter> registration = new FilterRegistrationBean<>(
                new InternalApiTokenFilter(properties.apiToken(), diagnostics.apiToken(), objectMapper, clock));
        registration.addUrlPatterns(URL_PATTERN);
        return registration;
    }
}
