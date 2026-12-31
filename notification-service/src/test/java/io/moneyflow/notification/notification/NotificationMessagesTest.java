package io.moneyflow.notification.notification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationMessagesTest {

    @Test
    void completedMessageContainsAmountAndCurrency() {
        assertThat(NotificationMessages.transferCompleted(new BigDecimal("100.50"), "EUR"))
                .isEqualTo("Вам поступил перевод 100,50\u00a0€");
    }

    @Test
    void amountIsPrintedWithoutExponent() {
        assertThat(NotificationMessages.transferCompleted(new BigDecimal("1E+3"), "USD"))
                .isEqualTo("Вам поступил перевод 1\u00a0000,00\u00a0$");
    }

    @Test
    void failedMessageTranslatesInsufficientFunds() {
        assertThat(NotificationMessages.transferFailed(new BigDecimal("25.00"), "EUR", "INSUFFICIENT_FUNDS"))
                .isEqualTo("Перевод 25,00\u00a0€ не выполнен: недостаточно средств");
    }

    @ParameterizedTest
    @CsvSource({
            "CURRENCY_MISMATCH, не совпадает валюта",
            "SAME_ACCOUNT, счёт списания и счёт зачисления совпадают",
            "INVALID_AMOUNT_PRECISION, слишком много знаков после запятой",
            "ACCOUNT_NOT_FOUND, счёт не найден",
            "FORBIDDEN, нет доступа к счёту списания",
            "ACCOUNT_CLOSED, банк отклонил перевод"
    })
    void failedMessageExplainsReasonInRussian(String code, String text) {
        assertThat(NotificationMessages.transferFailed(new BigDecimal("25.00"), "EUR", code))
                .isEqualTo("Перевод 25,00\u00a0€ не выполнен: " + text);
    }

    /** Разделитель «|», пробел в ожидаемом значении заменяется на неразрывный. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            0.5          | 0,50
            999          | 999,00
            1000         | 1 000,00
            1234567.5000 | 1 234 567,50
            10.1250      | 10,125
            """)
    void amountIsFormattedAsInWebClient(String amount, String expected) {
        assertThat(NotificationMessages.transferCompleted(new BigDecimal(amount), "RUB"))
                .isEqualTo("Вам поступил перевод " + expected.replace(' ', '\u00a0') + "\u00a0₽");
    }

    @Test
    void unknownCurrencyIsShownByCode() {
        assertThat(NotificationMessages.transferCompleted(BigDecimal.ONE, "GBP"))
                .isEqualTo("Вам поступил перевод 1,00\u00a0GBP");
    }

    @Test
    void nullArgumentsAreRejectedInsteadOfPrintingNull() {
        assertThatThrownBy(() -> NotificationMessages.transferCompleted(null, "EUR"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> NotificationMessages.transferCompleted(BigDecimal.ONE, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> NotificationMessages.transferFailed(BigDecimal.ONE, "EUR", null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void sentMessageHasNoFeeWhenThereIsNone() {
        assertThat(NotificationMessages.transferSent(new BigDecimal("100.50"), "EUR", null))
                .isEqualTo("Перевод 100,50\u00a0€ выполнен");
        assertThat(NotificationMessages.transferSent(new BigDecimal("100.50"), "EUR", BigDecimal.ZERO))
                .isEqualTo("Перевод 100,50\u00a0€ выполнен");
        assertThat(NotificationMessages.transferSent(new BigDecimal("100.50"), "EUR", new BigDecimal("0.0000")))
                .isEqualTo("Перевод 100,50\u00a0€ выполнен");
    }

    @Test
    void sentMessageMentionsFee() {
        assertThat(NotificationMessages.transferSent(new BigDecimal("100.50"), "EUR", new BigDecimal("1.50")))
                .isEqualTo("Перевод 100,50\u00a0€ выполнен, комиссия 1,50\u00a0€");
    }

    @Test
    void sentMessageRequiresAmountAndCurrency() {
        assertThatThrownBy(() -> NotificationMessages.transferSent(null, "EUR", null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> NotificationMessages.transferSent(BigDecimal.ONE, null, null))
                .isInstanceOf(NullPointerException.class);
    }
}
