package io.moneyflow.notification.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.moneyflow.notification.common.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;

/**
 * Пропускает запрос дальше, только если заголовок с секретом совпадает; иначе отвечает 401. Для GET под
 * {@code /internal/diagnostics/} это X-Diagnostics-Token, для всего остального X-Internal-Token: токен диагностики
 * не принимается ни для какого не-GET запроса, а внутренний токен не открывает диагностику.
 * Ответ одинаков для отсутствующего и неверного токена и для несуществующего пути. На какие пути действует
 * фильтр, определяет его регистрация ({@link InternalApiConfig}); Spring Security в сервисе нет.
 *
 * <p>Сравниваются SHA-256 от значений, а не сами строки: MessageDigest.isEqual работает за постоянное время,
 * а хеширование выравнивает длины, поэтому по времени ответа нельзя подобрать ни символы, ни длину секрета.
 * Значение заголовка нигде не логируется.
 */
public class InternalApiTokenFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Internal-Token";
    public static final String DIAGNOSTICS_HEADER = "X-Diagnostics-Token";

    private static final String DIAGNOSTICS_PREFIX = "/internal/diagnostics/";

    private final byte[] internalDigest;
    private final byte[] diagnosticsDigest;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public InternalApiTokenFilter(String internalToken, String diagnosticsToken, ObjectMapper objectMapper,
                                  Clock clock) {
        this.internalDigest = sha256(internalToken);
        this.diagnosticsDigest = sha256(diagnosticsToken);
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean diagnostics = isDiagnosticsRead(request);
        String provided = request.getHeader(diagnostics ? DIAGNOSTICS_HEADER : HEADER);
        byte[] expected = diagnostics ? diagnosticsDigest : internalDigest;
        if (provided == null || !MessageDigest.isEqual(expected, sha256(provided))) {
            reject(response);
            return;
        }
        chain.doFilter(request, response);
    }

    /**
     * Путь берётся из servletPath и pathInfo: их контейнер уже декодировал и нормализовал (без {@code ..} и
     * параметров после {@code ;}). По requestURI путь {@code /internal/diagnostics/../notifications} сошёл бы за
     * диагностику.
     */
    private static boolean isDiagnosticsRead(HttpServletRequest request) {
        if (!"GET".equals(request.getMethod())) {
            return false;
        }
        String pathInfo = request.getPathInfo();
        String path = pathInfo == null ? request.getServletPath() : request.getServletPath() + pathInfo;
        return path.startsWith(DIAGNOSTICS_PREFIX);
    }

    private void reject(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(),
                ApiError.of(clock, HttpStatus.UNAUTHORIZED.value(), "UNAUTHORIZED", "Authentication required"));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
