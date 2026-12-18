package io.moneyflow.account.auth;

import java.time.Instant;

/** Выданный refresh-токен. Значение существует только здесь и у клиента: в базе лежит хэш. */
public record IssuedRefreshToken(String value, Instant expiresAt) {

    // токен — это учётные данные, в логи он попадать не должен
    @Override
    public String toString() {
        return "IssuedRefreshToken[expiresAt=" + expiresAt + ", value=redacted]";
    }
}
