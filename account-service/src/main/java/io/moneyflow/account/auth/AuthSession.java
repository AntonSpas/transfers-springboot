package io.moneyflow.account.auth;

/** Итог входа, регистрации или обновления: тело ответа и refresh-токен, который уйдёт в cookie. */
public record AuthSession(AuthResponse response, IssuedRefreshToken refreshToken) {
}
