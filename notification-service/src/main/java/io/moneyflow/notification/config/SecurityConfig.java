package io.moneyflow.notification.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Подключение Spring Security меняет умолчания для всех путей, поэтому цепочек две, и порядок важен:
 * <ol>
 *   <li>{@code /internal/**}: Spring Security здесь ничего не решает ({@code permitAll}), доступ по-прежнему
 *       проверяет сервлетный фильтр {@link InternalApiTokenFilter} с токенами {@code X-Internal-Token} и
 *       {@code X-Diagnostics-Token}. Пользовательский JWT этих путей не открывает. Адреса с {@code ..}, {@code ;}
 *       и {@code //} отклоняет файервол Spring Security (400) ещё до фильтра с секретами.</li>
 *   <li>всё остальное: JWT (Bearer), выданный account-service, проверяется открытым ключом. Открыты только
 *       health-проверки и метрики. Ответы 401 и 403 отдаёт {@link ApiErrorSecurityHandler} в формате ApiError.</li>
 * </ol>
 *
 * <p>Декодер передаётся в цепочку явно, поэтому он создаётся при старте: без валидного public.pem сервис не
 * запустится (в тестах декодер подменяется {@code @Primary}-бином).
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    ApiErrorSecurityHandler apiErrorSecurityHandler(ObjectMapper objectMapper, Clock clock) {
        return new ApiErrorSecurityHandler(objectMapper, clock);
    }

    @Bean
    @Order(1)
    SecurityFilterChain internalFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/internal/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain apiFilterChain(HttpSecurity http,
                                       ApiErrorSecurityHandler errorHandler,
                                       JwtDecoder jwtDecoder,
                                       JwtAuthenticationConverter jwtAuthenticationConverter) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // страница ошибки контейнера: иначе любой 4xx/5xx превращался бы в 401
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // /actuator/prometheus открыт только пока сервис доступен лишь во внутренней сети
                        .requestMatchers("/actuator/health/**", "/actuator/prometheus").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth -> oauth
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint(errorHandler)
                        .accessDeniedHandler(errorHandler))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(errorHandler)
                        .accessDeniedHandler(errorHandler));
        return http.build();
    }
}
