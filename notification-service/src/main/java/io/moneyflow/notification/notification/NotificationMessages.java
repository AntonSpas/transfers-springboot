package io.moneyflow.notification.notification;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Тексты уведомлений. Отдельный класс без Spring, чтобы шаблоны проверялись обычными unit-тестами.
 * Сумма выводится через {@link BigDecimal#toPlainString()} (без экспоненты).
 *
 * <p>Аргументы обязательны: разбор события (потребитель) отсекает сообщения без них до вызова шаблона,
 * а {@code NullPointerException} здесь лучше, чем уведомление с текстом «null».
 */
public final class NotificationMessages {

    static final String INSUFFICIENT_FUNDS = "INSUFFICIENT_FUNDS";

    private NotificationMessages() {
    }

    /** Получателю: «Вам поступил перевод 100.50 EUR». */
    public static String transferCompleted(BigDecimal amount, String currency) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        return "Вам поступил перевод " + amount.toPlainString() + " " + currency;
    }

    /**
     * Отправителю: «Перевод 100.50 EUR выполнен»; при ненулевой комиссии: «Перевод 100.50 EUR выполнен, комиссия
     * 1.00 EUR». Комиссия отправитель платит сверх суммы, поэтому её полезно видеть сразу.
     */
    public static String transferSent(BigDecimal amount, String currency, BigDecimal fee) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        String base = "Перевод " + amount.toPlainString() + " " + currency + " выполнен";
        if (fee == null || fee.signum() == 0) {
            return base;
        }
        return base + ", комиссия " + fee.toPlainString() + " " + currency;
    }

    /** Инициатору: «Перевод 100.50 EUR не выполнен: недостаточно средств». */
    public static String transferFailed(BigDecimal amount, String currency, String reason) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(reason, "reason");
        return "Перевод " + amount.toPlainString() + " " + currency + " не выполнен: " + reasonText(reason);
    }

    /** Получателю исходного перевода: «Перевод 100.50 EUR возвращён отправителю, сумма списана с вашего счёта». */
    public static String transferReversed(BigDecimal amount, String currency) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        return "Перевод " + amount.toPlainString() + " " + currency
                + " возвращён отправителю, сумма списана с вашего счёта";
    }

    /** Известный код переводится на русский, остальные выводятся как есть. */
    private static String reasonText(String reason) {
        return INSUFFICIENT_FUNDS.equals(reason) ? "недостаточно средств" : reason;
    }
}
