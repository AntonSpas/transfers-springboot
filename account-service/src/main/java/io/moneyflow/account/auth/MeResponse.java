package io.moneyflow.account.auth;

import java.util.UUID;

/**
 * Профиль текущего пользователя; полное имя отдаётся только ему самому. У пользователей, зарегистрированных до
 * появления имени, {@code firstName} и {@code lastName} равны {@code null}.
 */
public record MeResponse(UUID userId, String email, String firstName, String lastName) {

    // почта и имя не должны попадать в логи
    @Override
    public String toString() {
        return "MeResponse[userId=" + userId + "]";
    }
}
