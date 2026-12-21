package io.moneyflow.transfer.transfer;

import java.util.Locale;

/** Значение параметра {@code direction} списка переводов. Без параметра действует {@link #ALL}. */
public enum TransferListDirection {
    /** Переводы, где пользователь инициатор. */
    OUTGOING,
    /** Переводы, зачисленные на счета пользователя (только {@code COMPLETED} и {@code REVERSED}). */
    INCOMING,
    /** Исходящие и входящие вместе; перевод между своими счетами показывается один раз, как исходящий. */
    ALL;

    /** Регистр не важен; {@code null} это {@link #ALL}; остальное это 400 {@code INVALID_LIST_PARAMETER}. */
    public static TransferListDirection parse(String value) {
        if (value == null) {
            return ALL;
        }
        try {
            return valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidListParameterException("direction must be one of: outgoing, incoming, all");
        }
    }
}
