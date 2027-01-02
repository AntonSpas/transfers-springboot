package io.moneyflow.notification.notification;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;

/**
 * Тексты уведомлений. Отдельный класс без Spring, чтобы шаблоны проверялись обычными unit-тестами.
 *
 * <p>Суммы выводятся так же, как в веб-клиенте: «1 234 567,50 ₽» — запятая, не меньше двух знаков после неё,
 * разряды и знак валюты отделены неразрывным пробелом. Формат собирается без {@code Locale}: разделители
 * русской локали различаются между версиями JDK.
 *
 * <p>Аргументы обязательны: разбор события (потребитель) отсекает сообщения без них до вызова шаблона,
 * а {@code NullPointerException} здесь лучше, чем уведомление с текстом «null».
 */
public final class NotificationMessages {

    private static final char NBSP = '\u00a0';

    private static final Map<String, String> CURRENCY_SIGNS = Map.of("RUB", "₽", "USD", "$", "EUR", "€");

    /** Коды отказа, которые transfer-service кладёт в событие (см. его {@code AccountServiceClient}). */
    private static final Map<String, String> REASONS = Map.of(
            "INSUFFICIENT_FUNDS", "недостаточно средств",
            "CURRENCY_MISMATCH", "не совпадает валюта",
            "SAME_ACCOUNT", "счёт списания и счёт зачисления совпадают",
            "INVALID_AMOUNT_PRECISION", "слишком много знаков после запятой",
            "ACCOUNT_NOT_FOUND", "счёт не найден",
            "FORBIDDEN", "нет доступа к счёту списания");

    private static final String UNKNOWN_REASON = "банк отклонил перевод";

    private NotificationMessages() {
    }

    /** Получателю: «Вам поступил перевод 100,50 €». */
    public static String transferCompleted(BigDecimal amount, String currency) {
        return "Вам поступил перевод " + money(amount, currency);
    }

    /**
     * Отправителю: «Перевод 100,50 € выполнен»; при ненулевой комиссии: «Перевод 100,50 € выполнен, комиссия
     * 1,00 €». Комиссию отправитель платит сверх суммы, поэтому её полезно видеть сразу.
     */
    public static String transferSent(BigDecimal amount, String currency, BigDecimal fee) {
        String base = "Перевод " + money(amount, currency) + " выполнен";
        if (fee == null || fee.signum() == 0) {
            return base;
        }
        return base + ", комиссия " + money(fee, currency);
    }

    /** Инициатору: «Перевод 100,50 € не выполнен: недостаточно средств». */
    public static String transferFailed(BigDecimal amount, String currency, String reason) {
        Objects.requireNonNull(reason, "reason");
        // Незнакомый код пользователю не показываем: он виден в диагностике transfer-service.
        return "Перевод " + money(amount, currency) + " не выполнен: " + REASONS.getOrDefault(reason, UNKNOWN_REASON);
    }

    /** Получателю исходного перевода: «Перевод 100,50 € возвращён отправителю, сумма списана с вашего счёта». */
    public static String transferReversed(BigDecimal amount, String currency) {
        return "Перевод " + money(amount, currency) + " возвращён отправителю, сумма списана с вашего счёта";
    }

    /**
     * Отправителю о возврате: «Вы вернули перевод 100,50 €: деньги снова на вашем счёте»; при ненулевой комиссии:
     * «Вы вернули перевод 100,50 €: сумма и комиссия 1,00 € снова на вашем счёте».
     */
    public static String transferReturned(BigDecimal amount, String currency, BigDecimal fee) {
        String base = "Вы вернули перевод " + money(amount, currency);
        if (fee == null || fee.signum() == 0) {
            return base + ": деньги снова на вашем счёте";
        }
        return base + ": сумма и комиссия " + money(fee, currency) + " снова на вашем счёте";
    }

    private static String money(BigDecimal amount, String currency) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        BigDecimal value = amount.stripTrailingZeros();
        if (value.scale() < 2) {
            value = value.setScale(2);
        }
        String plain = value.toPlainString();
        int point = plain.indexOf('.');
        StringBuilder result = new StringBuilder(plain.substring(0, point));
        for (int i = point - 3; i > 0; i -= 3) {
            result.insert(i, NBSP);
        }
        return result.append(',')
                .append(plain, point + 1, plain.length())
                .append(NBSP)
                .append(CURRENCY_SIGNS.getOrDefault(currency, currency))
                .toString();
    }
}
