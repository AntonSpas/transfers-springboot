package io.moneyflow.account.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.moneyflow.account.common.ApiError;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

import java.nio.charset.StandardCharsets;

/**
 * Отдельная цепочка для {@code /internal/diagnostics/**}: разрешён только GET с верным X-Diagnostics-Token,
 * всё остальное запрещено (без токена 401, с токеном 403). Стоит раньше цепочки {@code /internal/**}
 * (InternalSecurityConfig), поэтому INTERNAL_API_TOKEN здесь ничего не открывает, а токен диагностики не действует
 * на остальных путях {@code /internal/**}, где двигаются деньги.
 */
@Configuration
@EnableConfigurationProperties(DiagnosticsProperties.class)
public class DiagnosticsSecurityConfig {

    private static final String PATHS = "/internal/diagnostics/**";

    private final DiagnosticsProperties properties;

    DiagnosticsSecurityConfig(DiagnosticsProperties properties, InternalApiProperties internalProperties) {
        // одинаковые секреты свели бы разделение на нет: токен диагностики смог бы двигать деньги
        if (properties.apiToken().equals(internalProperties.apiToken())) {
            throw new IllegalStateException("DIAGNOSTICS_API_TOKEN не должен совпадать с INTERNAL_API_TOKEN");
        }
        this.properties = properties;
    }

    @Bean
    @Order(0)
    SecurityFilterChain diagnosticsFilterChain(HttpSecurity http, ObjectMapper objectMapper) throws Exception {
        ApiErrorSecurityHandler errors = new ApiErrorSecurityHandler(objectMapper);
        http
                .securityMatcher(PATHS)
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new DiagnosticsTokenFilter(properties.apiToken()), AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, PATHS).hasRole(DiagnosticsTokenFilter.ROLE)
                        .anyRequest().denyAll())
                .exceptionHandling(ex -> ex
                        // не errors: он предложил бы клиенту Bearer, а здесь другой способ аутентификации
                        .authenticationEntryPoint((request, response, authException) -> {
                            response.setStatus(HttpStatus.UNAUTHORIZED.value());
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            objectMapper.writeValue(response.getOutputStream(), ApiError.of(
                                    HttpStatus.UNAUTHORIZED.value(), "UNAUTHORIZED", "Authentication required"));
                        })
                        .accessDeniedHandler(errors));
        return http.build();
    }
}
