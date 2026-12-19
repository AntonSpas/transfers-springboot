package io.moneyflow.account.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Публичное API: access-токен JWT (RS256) в заголовке Authorization: Bearer. /internal/** сюда не попадает:
 * для него есть отдельная цепочка (InternalSecurityConfig), пользовательский JWT там не действует.
 * Сессий нет. Единственная cookie — refresh-токен: HttpOnly, SameSite=Strict, Path=/auth, и читают её только
 * /auth/refresh и /auth/logout. Поэтому CSRF-защита отключена: остальные эндпоинты cookie не получают и
 * авторизуются заголовком Authorization, а межсайтовый запрос к этим двум браузер отправит без cookie.
 * Единственное, что мог бы сделать чужой сайт, — выход; из-за SameSite=Strict и это не получится.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /** Эндпоинты, которые открыты без токена и вообще не читают заголовок Authorization. */
    private static final Set<String> AUTH_PATHS = Set.of("/auth/register", "/auth/login", "/auth/refresh", "/auth/logout");

    @Bean
    @Order(2)
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper objectMapper) throws Exception {
        ApiErrorSecurityHandler errors = new ApiErrorSecurityHandler(objectMapper);
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health/**", "/actuator/prometheus").permitAll()
                        .requestMatchers(AUTH_PATHS.toArray(String[]::new)).permitAll()
                        // описание API и Swagger UI; выключаются свойством API_DOCS_ENABLED (тогда здесь будет 404)
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml",
                                "/swagger-ui.html", "/swagger-ui/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth -> oauth
                        .bearerTokenResolver(bearerTokenResolver())
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors));
        return http.build();
    }

    /**
     * Claim {@code roles} (массив строк) превращается в authorities с префиксом {@code ROLE_};
     * имя аутентификации — {@code sub}, то есть id пользователя.
     */
    static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    /**
     * На эндпоинтах /auth/* заголовок Authorization игнорируется. Иначе клиент с истёкшим access-токеном
     * (срок жизни 15 минут) получал бы 401 именно при обновлении или повторном входе, если его HTTP-клиент
     * по привычке подставляет старый токен.
     */
    private static BearerTokenResolver bearerTokenResolver() {
        DefaultBearerTokenResolver delegate = new DefaultBearerTokenResolver();
        return (HttpServletRequest request) -> isAuthPath(request) ? null : delegate.resolve(request);
    }

    private static boolean isAuthPath(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return AUTH_PATHS.contains(path);
    }
}
