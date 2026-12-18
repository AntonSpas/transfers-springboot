package io.moneyflow.account.auth;

import io.moneyflow.account.ratelimit.RateLimitProperties;
import io.moneyflow.account.ratelimit.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Правила ограничения частоты для /auth/*: вход (адрес + почта), регистрация и обновление токена (адрес).
 *
 * <p>Адрес берётся из {@code remoteAddr}. Заголовку X-Forwarded-For не доверяем: клиент мог бы подставить любой адрес
 * и обойти лимит. Доверие к нему (список своих прокси) появится вместе с обратным прокси в стадии 3; до тех пор
 * за прокси все клиенты выглядят одним адресом.
 */
@Component
public class AuthRateLimits {

    private final RateLimiter limiter;
    private final RateLimitProperties properties;

    public AuthRateLimits(RateLimiter limiter, RateLimitProperties properties) {
        this.limiter = limiter;
        this.properties = properties;
    }

    public void login(HttpServletRequest request, String email) {
        String subject = request.getRemoteAddr() + ":" + RateLimiter.fingerprint(email.strip().toLowerCase(Locale.ROOT));
        limiter.require("login", subject, properties.login());
    }

    public void register(HttpServletRequest request) {
        limiter.require("register", request.getRemoteAddr(), properties.register());
    }

    public void refresh(HttpServletRequest request) {
        limiter.require("refresh", request.getRemoteAddr(), properties.refresh());
    }
}
