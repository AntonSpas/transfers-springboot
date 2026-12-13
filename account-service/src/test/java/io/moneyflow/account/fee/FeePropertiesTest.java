package io.moneyflow.account.fee;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Свойства комиссий: значения по умолчанию, привязка из конфигурации, проверка при старте. */
class FeePropertiesTest {

    private static FeeProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values)).bindOrCreate("app.fees", FeeProperties.class);
    }

    @Test
    void withoutSettings_feeIsDisabled() {
        FeeProperties properties = bind(Map.of());

        assertThat(properties.transfer().percent()).isEqualByComparingTo("0");
        assertThat(properties.transfer().minimum()).isEmpty();
        assertThat(properties.transfer().enabled()).isFalse();
    }

    @Test
    void bindsPercentAndMinimumByCurrency() {
        FeeProperties properties = bind(Map.of(
                "app.fees.transfer.percent", "0.5",
                "app.fees.transfer.minimum.RUB", "1",
                "app.fees.transfer.minimum.usd", "0.01"));

        assertThat(properties.transfer().percent()).isEqualByComparingTo("0.5");
        assertThat(properties.transfer().enabled()).isTrue();
        // ключи из переменных окружения приходят в нижнем регистре: код валюты нормализуется
        assertThat(properties.transfer().minimum()).containsOnlyKeys("RUB", "USD");
        assertThat(properties.transfer().minimum().get("USD")).isEqualByComparingTo("0.01");
    }

    @Test
    void acceptsBoundaryPercents() {
        assertThat(bind(Map.of("app.fees.transfer.percent", "0")).transfer().enabled()).isFalse();
        assertThat(bind(Map.of("app.fees.transfer.percent", "100")).transfer().enabled()).isTrue();
        assertThat(bind(Map.of("app.fees.transfer.percent", "0.0001")).transfer().enabled()).isTrue();
    }

    @Test
    void rejectsPercentOutOfRange() {
        assertThatThrownBy(() -> bind(Map.of("app.fees.transfer.percent", "-0.1")))
                .hasStackTraceContaining("app.fees.transfer.percent должен быть от 0 до 100");
        assertThatThrownBy(() -> bind(Map.of("app.fees.transfer.percent", "100.01")))
                .hasStackTraceContaining("app.fees.transfer.percent должен быть от 0 до 100");
    }

    @Test
    void rejectsPercentWithTooManyFractionDigits() {
        assertThatThrownBy(() -> bind(Map.of("app.fees.transfer.percent", "0.00001")))
                .hasStackTraceContaining("не больше 4 знаков");
    }

    @Test
    void rejectsNonNumericPercent() {
        assertThatThrownBy(() -> bind(Map.of("app.fees.transfer.percent", "half")))
                .hasStackTraceContaining("app.fees.transfer.percent");
    }

    @Test
    void rejectsNegativeMinimum() {
        assertThatThrownBy(() -> bind(Map.of("app.fees.transfer.minimum.RUB", "-1")))
                .hasStackTraceContaining("app.fees.transfer.minimum.RUB должен быть не меньше 0");
    }

    @Test
    void rejectsMinimumWithTooManyFractionDigits() {
        assertThatThrownBy(() -> bind(Map.of("app.fees.transfer.minimum.RUB", "0.00001")))
                .hasStackTraceContaining("app.fees.transfer.minimum.RUB допускает не больше 4 знаков");
    }

    @Test
    void rejectsMinimumKeyThatIsNotACurrencyCode() {
        assertThatThrownBy(() -> bind(Map.of("app.fees.transfer.minimum.RUBLE", "1")))
                .hasStackTraceContaining("ключ должен быть кодом валюты из трёх букв");
    }

    @Test
    void rejectsSameCurrencyInDifferentCase() {
        assertThatThrownBy(() -> new FeeProperties.Transfer(BigDecimal.ONE,
                Map.of("RUB", BigDecimal.ONE, "rub", BigDecimal.TEN)))
                .hasMessageContaining("указана дважды");
    }

    @Test
    void directConstruction_validatesToo() {
        assertThatThrownBy(() -> new FeeProperties.Transfer(null, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FeeProperties.Transfer(BigDecimal.ONE, Map.of("RUB", BigDecimal.valueOf(-1))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new FeeProperties(null).transfer().enabled()).isFalse();
    }
}
