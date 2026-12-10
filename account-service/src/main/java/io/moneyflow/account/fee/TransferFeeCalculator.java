package io.moneyflow.account.fee;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Расчёт комиссии за перевод: процент от суммы, округление {@code HALF_UP} до точности валюты, затем не меньше
 * минимума валюты. Нулевая ставка отключает комиссию целиком. Комиссия может округлиться до нуля (например,
 * 1% от 0,49 при двух знаках): тогда перевод идёт без комиссии и без записи в {@code FEES}.
 * <p>
 * Комиссия считается один раз, при первом выполнении перевода, и хранится в проводках; повтор читает её
 * оттуда, поэтому смена ставки не влияет на уже выполненные переводы.
 */
@Component
public class TransferFeeCalculator {

    private static final int AMOUNT_SCALE = 4;

    private final FeeProperties.Transfer properties;

    public TransferFeeCalculator(FeeProperties properties) {
        this.properties = properties.transfer();
    }

    /**
     * @param amount     сумма перевода, уже проверенная по точности валюты
     * @param currency   код валюты перевода (ключ минимума)
     * @param minorUnits число знаков валюты после запятой ({@code currencies.minor_units})
     * @return комиссия со шкалой 4 (как у сумм в БД); {@code 0}, если комиссии нет
     */
    public BigDecimal fee(BigDecimal amount, String currency, int minorUnits) {
        if (!properties.enabled()) {
            return zero();
        }
        BigDecimal fee = amount.multiply(properties.percent())
                .movePointLeft(2)
                .setScale(minorUnits, RoundingMode.HALF_UP);
        BigDecimal minimum = properties.minimum().get(currency);
        if (minimum != null) {
            fee = fee.max(minimum.setScale(minorUnits, RoundingMode.HALF_UP));
        }
        return fee.setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(AMOUNT_SCALE);
    }
}
