package io.moneyflow.account.auth;

import java.util.Locale;

/**
 * Имя, которое видят другие пользователи: имя и первая буква фамилии («Анна П.»). Фамилия сокращается здесь, до того
 * как данные уходят из сервиса. Значение персональное: в логи, диагностику и события не выводится.
 */
public final class PublicName {

    private PublicName() {
    }

    /** {@code null}, если имени или фамилии нет (пользователи, заведённые раньше). */
    public static String of(String firstName, String lastName) {
        if (firstName == null || firstName.isEmpty() || lastName == null || lastName.isEmpty()) {
            return null;
        }
        return firstName + " " + lastName.substring(0, 1).toUpperCase(Locale.ROOT) + ".";
    }
}
