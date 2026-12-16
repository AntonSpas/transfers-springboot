package io.moneyflow.assistant.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;

/**
 * Проверка заголовка Origin на всех путях. Слушать только 127.0.0.1 мало: страница любого сайта, открытая в
 * браузере на этой машине, тоже может слать запросы на localhost. Браузер подписывает их своим Origin.
 * Запросы без Origin (IDE, curl) и с локального адреса проходят, остальные получают 403. MCP-спецификация
 * требует такой проверки, а Spring AI по умолчанию её не делает.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LocalOriginFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(LocalOriginFilter.class);

    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        for (String origin : Collections.list(request.getHeaders("Origin"))) {
            if (!isLocal(origin)) {
                log.warn("Отклонён запрос с чужим Origin: {}", origin.substring(0, Math.min(origin.length(), 200)));
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
        }
        chain.doFilter(request, response);
    }

    static boolean isLocal(String origin) {
        URI uri;
        try {
            uri = new URI(origin);
        } catch (URISyntaxException e) {
            return false;
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        return ("http".equals(scheme) || "https".equals(scheme))
                && host != null && LOCAL_HOSTS.contains(host.toLowerCase(Locale.ROOT));
    }
}
