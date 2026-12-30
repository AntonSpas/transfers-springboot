package io.moneyflow.account.auth;

import java.text.Normalizer;

/**
 * Правила имени и фамилии: от {@value #MIN_LENGTH} до {@value #MAX_LENGTH} символов, только русские или только
 * латинские буквы; дефис, апостроф и пробел допускаются по одному и только между буквами. Имя и фамилия пишутся
 * одним алфавитом. Значения персональные: в логи и диагностику не выводятся.
 */
final class PersonName {

    static final int MIN_LENGTH = 2;
    static final int MAX_LENGTH = 50;

    private static final String CYRILLIC = "[А-Яа-яЁё]+(?:[ '-][А-Яа-яЁё]+)*";
    private static final String LATIN = "[A-Za-z]+(?:[ '-][A-Za-z]+)*";

    static final String PATTERN = "(?:" + CYRILLIC + ")|(?:" + LATIN + ")";

    private PersonName() {
    }

    /**
     * Приводит ввод к виду, в котором он проверяется и хранится: составные символы собираются (буква «й» может
     * прийти двумя кодами), пробелы по краям убираются, типографский апостроф (так его набирает iPhone)
     * заменяется обычным.
     */
    static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        return Normalizer.normalize(raw, Normalizer.Form.NFC).strip().replace('\u2019', '\'');
    }

    /** Оба значения написаны одним алфавитом. Вызывается для значений, уже прошедших {@link #PATTERN}. */
    static boolean sameAlphabet(String firstName, String lastName) {
        return isCyrillic(firstName) == isCyrillic(lastName);
    }

    private static boolean isCyrillic(String value) {
        return value.chars().anyMatch(c -> Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CYRILLIC);
    }
}
