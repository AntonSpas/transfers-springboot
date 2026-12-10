package io.moneyflow.account.fee;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Настройки комиссий. Неверные значения останавливают старт с понятным сообщением.
 * Пополнение комиссии не имеет.
 *
 * @param transfer комиссия за перевод
 */
@ConfigurationProperties(prefix = "app.fees")
public record FeeProperties(@DefaultValue Transfer transfer) {

    public FeeProperties {
        if (transfer == null) {
            transfer = new Transfer(BigDecimal.ZERO, Map.of());
        }
    }

    /**
     * Комиссия за перевод: платит отправитель сверх суммы, получатель получает сумму целиком.
     *
     * @param percent ставка в процентах от суммы, от 0 до 100 включительно, не более 4 знаков после запятой;
     *                0 отключает комиссию целиком (минимум при этом не применяется)
     * @param minimum минимальная комиссия по валюте счёта: ключ — код валюты (регистр не важен, из переменных
     *                окружения ключи приходят в нижнем регистре), значение не меньше 0, не более 4 знаков
     *                после запятой. Валюты без записи минимума не имеют. Код валюты при старте не сверяется
     *                с таблицей {@code currencies}: запись для неизвестной валюты просто не применяется.
     */
    public record Transfer(@DefaultValue("0") BigDecimal percent, Map<String, BigDecimal> minimum) {

        private static final int MAX_SCALE = 4;
        private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

        public Transfer {
            if (percent == null) {
                throw new IllegalArgumentException("app.fees.transfer.percent не задан");
            }
            if (percent.signum() < 0 || percent.compareTo(HUNDRED) > 0) {
                throw new IllegalArgumentException(
                        "app.fees.transfer.percent должен быть от 0 до 100, получено: " + percent.toPlainString());
            }
            if (percent.stripTrailingZeros().scale() > MAX_SCALE) {
                throw new IllegalArgumentException("app.fees.transfer.percent допускает не больше "
                        + MAX_SCALE + " знаков после запятой, получено: " + percent.toPlainString());
            }
            Map<String, BigDecimal> normalized = new HashMap<>();
            if (minimum != null) {
                minimum.forEach((rawCode, value) -> {
                    String code = rawCode == null ? "" : rawCode.trim().toUpperCase(Locale.ROOT);
                    if (!code.matches("[A-Z]{3}")) {
                        throw new IllegalArgumentException(
                                "app.fees.transfer.minimum: ключ должен быть кодом валюты из трёх букв, получено: '"
                                        + rawCode + "'");
                    }
                    if (value == null || value.signum() < 0) {
                        throw new IllegalArgumentException(
                                "app.fees.transfer.minimum." + code + " должен быть не меньше 0, получено: " + value);
                    }
                    if (value.stripTrailingZeros().scale() > MAX_SCALE) {
                        throw new IllegalArgumentException("app.fees.transfer.minimum." + code
                                + " допускает не больше " + MAX_SCALE + " знаков после запятой, получено: "
                                + value.toPlainString());
                    }
                    if (normalized.put(code, value) != null) {
                        throw new IllegalArgumentException(
                                "app.fees.transfer.minimum: валюта " + code + " указана дважды (регистр не важен)");
                    }
                });
            }
            minimum = Map.copyOf(normalized);
        }

        /** Комиссия включена, если ставка больше нуля. */
        public boolean enabled() {
            return percent.signum() > 0;
        }
    }
}
