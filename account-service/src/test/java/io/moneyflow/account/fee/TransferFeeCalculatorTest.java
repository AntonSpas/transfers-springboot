package io.moneyflow.account.fee;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Расчёт комиссии: ставка, округление HALF_UP до точности валюты, минимум по валюте, отключение нулевой ставкой. */
class TransferFeeCalculatorTest {

    private static TransferFeeCalculator calculator(String percent, Map<String, BigDecimal> minimum) {
        return new TransferFeeCalculator(new FeeProperties(new FeeProperties.Transfer(new BigDecimal(percent), minimum)));
    }

    private static TransferFeeCalculator calculator(String percent) {
        return calculator(percent, Map.of());
    }

    private static BigDecimal rub(TransferFeeCalculator calculator, String amount) {
        return calculator.fee(new BigDecimal(amount), "RUB", 2);
    }

    @Test
    void zeroRate_disablesFee_evenWithMinimum() {
        TransferFeeCalculator calculator = calculator("0", Map.of("RUB", new BigDecimal("5")));

        BigDecimal fee = rub(calculator, "100.00");

        assertThat(fee).isEqualByComparingTo("0");
        assertThat(fee.scale()).isEqualTo(4);
    }

    @Test
    void percentOfAmount() {
        assertThat(rub(calculator("0.5"), "100.00")).isEqualByComparingTo("0.50");
        assertThat(rub(calculator("1"), "1000.00")).isEqualByComparingTo("10.00");
        assertThat(rub(calculator("100"), "10.00")).isEqualByComparingTo("10.00");
    }

    @Test
    void roundsHalfUpToCurrencyPrecision() {
        // 1% от 123,45 = 1,2345 → 1,23
        assertThat(rub(calculator("1"), "123.45")).isEqualByComparingTo("1.23");
        // ровно половина копейки округляется вверх: 1% от 0,50 = 0,005 → 0,01
        assertThat(rub(calculator("1"), "0.50")).isEqualByComparingTo("0.01");
        // 12,5% от 0,04 = 0,005 → 0,01
        assertThat(rub(calculator("12.5"), "0.04")).isEqualByComparingTo("0.01");
        // меньше половины копейки: 1% от 0,49 = 0,0049 → 0,00
        assertThat(rub(calculator("1"), "0.49")).isEqualByComparingTo("0.00");
    }

    @Test
    void roundsToCurrencyWithoutFractionDigits() {
        // 1% от 150 = 1,5 → 2 при нуле знаков после запятой
        assertThat(calculator("1").fee(new BigDecimal("150"), "JPY", 0)).isEqualByComparingTo("2");
        assertThat(calculator("1").fee(new BigDecimal("149"), "JPY", 0)).isEqualByComparingTo("1");
    }

    @Test
    void minimumRaisesSmallFee() {
        TransferFeeCalculator calculator = calculator("1", Map.of("RUB", new BigDecimal("1")));

        // 1% от 10,00 = 0,10, минимум 1,00
        assertThat(rub(calculator, "10.00")).isEqualByComparingTo("1.00");
        // комиссия больше минимума остаётся как есть
        assertThat(rub(calculator, "1000.00")).isEqualByComparingTo("10.00");
        // комиссия, округлённая до нуля, тоже поднимается до минимума
        assertThat(rub(calculator, "0.49")).isEqualByComparingTo("1.00");
    }

    @Test
    void minimumIsPerCurrency() {
        TransferFeeCalculator calculator = calculator("1", Map.of("RUB", new BigDecimal("1")));

        assertThat(calculator.fee(new BigDecimal("10.00"), "USD", 2)).isEqualByComparingTo("0.10");
        assertThat(calculator.fee(new BigDecimal("10.00"), "RUB", 2)).isEqualByComparingTo("1.00");
    }

    @Test
    void minimumIsRoundedToCurrencyPrecision() {
        TransferFeeCalculator calculator = calculator("1", Map.of("RUB", new BigDecimal("0.005")));

        // 1% от 0,10 = 0,001 → 0,00; минимум 0,005 округляется до 0,01
        assertThat(rub(calculator, "0.10")).isEqualByComparingTo("0.01");
    }

    @Test
    void zeroMinimumChangesNothing() {
        TransferFeeCalculator calculator = calculator("1", Map.of("RUB", BigDecimal.ZERO));

        assertThat(rub(calculator, "0.49")).isEqualByComparingTo("0.00");
        assertThat(rub(calculator, "123.45")).isEqualByComparingTo("1.23");
    }

    @Test
    void resultAlwaysHasDatabaseScale() {
        assertThat(rub(calculator("1"), "123.45").scale()).isEqualTo(4);
        assertThat(rub(calculator("0"), "123.45").scale()).isEqualTo(4);
        assertThat(calculator("1").fee(new BigDecimal("150"), "JPY", 0).scale()).isEqualTo(4);
    }
}
