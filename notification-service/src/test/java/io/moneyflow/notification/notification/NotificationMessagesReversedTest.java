package io.moneyflow.notification.notification;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Текст уведомления о возврате: сумма без экспоненты, аргументы обязательны. */
class NotificationMessagesReversedTest {

    @Test
    void senderMessageMentionsTheReturnedFee() {
        assertThat(NotificationMessages.transferReturned(new BigDecimal("100.55"), "EUR", new BigDecimal("1.01")))
                .isEqualTo("Вы вернули перевод 100,55\u00a0€: сумма и комиссия 1,01\u00a0€ снова на вашем счёте");
        assertThat(NotificationMessages.transferReturned(new BigDecimal("100.55"), "EUR", BigDecimal.ZERO))
                .isEqualTo("Вы вернули перевод 100,55\u00a0€: деньги снова на вашем счёте");
        assertThat(NotificationMessages.transferReturned(BigDecimal.ONE, "RUB", null))
                .isEqualTo("Вы вернули перевод 1,00\u00a0₽: деньги снова на вашем счёте");
    }

    @Test
    void reversedMessageNamesAmountAndCurrency() {
        assertThat(NotificationMessages.transferReversed(new BigDecimal("100.50"), "EUR"))
                .isEqualTo("Перевод 100,50\u00a0€ возвращён отправителю, сумма списана с вашего счёта");
    }

    @Test
    void amountIsPlainWithoutExponent() {
        assertThat(NotificationMessages.transferReversed(new BigDecimal("1E+3"), "RUB"))
                .contains("1\u00a0000,00\u00a0₽")
                .doesNotContain("E+");
    }

    @Test
    void argumentsAreRequired() {
        assertThatThrownBy(() -> NotificationMessages.transferReversed(null, "EUR"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> NotificationMessages.transferReversed(BigDecimal.ONE, null))
                .isInstanceOf(NullPointerException.class);
    }
}
