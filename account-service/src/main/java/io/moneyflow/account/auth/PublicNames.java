package io.moneyflow.account.auth;

import org.springframework.stereotype.Component;

import java.util.UUID;

/** Отдаёт другим частям сервиса только сокращённое имя пользователя ({@link PublicName}). */
@Component
public class PublicNames {

    private final UserRepository users;

    public PublicNames(UserRepository users) {
        this.users = users;
    }

    /** {@code null}, если пользователя нет или у него нет имени. */
    public String of(UUID userId) {
        return users.findById(userId)
                .map(user -> PublicName.of(user.getFirstName(), user.getLastName()))
                .orElse(null);
    }
}
