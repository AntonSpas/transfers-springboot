package io.moneyflow.account.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Cookie с refresh-токеном: {@code HttpOnly} (скрипт страницы токен не прочитает), {@code SameSite=Strict}
 * (чужие сайты не заставят браузер её отправить) и {@code Path=/auth} (на остальные запросы она не уходит).
 * Значение токена нигде не логируется.
 */
@Component
public class RefreshCookies {

    static final String NAME = "refresh_token";
    static final String PATH = "/auth";

    private final RefreshCookieProperties properties;
    private final Clock clock;

    public RefreshCookies(RefreshCookieProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** Значение cookie из запроса или {@code null}, если её нет. */
    public String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (NAME.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    /** Выставляет cookie со сроком жизни до окончания срока токена. */
    public void set(HttpServletResponse response, IssuedRefreshToken token) {
        Duration maxAge = Duration.between(clock.instant(), token.expiresAt());
        write(response, token.value(), maxAge.isNegative() ? Duration.ZERO : maxAge);
    }

    /** Просит браузер удалить cookie. */
    public void clear(HttpServletResponse response) {
        write(response, "", Duration.ZERO);
    }

    private void write(HttpServletResponse response, String value, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(properties.secure())
                .sameSite("Strict")
                .path(PATH)
                .maxAge(maxAge.toSeconds())
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
