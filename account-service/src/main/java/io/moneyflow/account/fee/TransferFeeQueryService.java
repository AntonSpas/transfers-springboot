package io.moneyflow.account.fee;

import io.moneyflow.account.account.Account;
import io.moneyflow.account.account.AccountService;
import io.moneyflow.account.account.Currency;
import io.moneyflow.account.account.CurrencyRepository;
import io.moneyflow.account.account.UnsupportedCurrencyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Комиссия будущего перевода со своего счёта. Считает тот же {@link TransferFeeCalculator}, что и сам перевод,
 * поэтому правила округления и минимумы не расходятся. Только чтение: счёт не блокируется, баланс не проверяется,
 * ничего не записывается. Окончательную комиссию определяет перевод: если между расчётом и отправкой сменить
 * ставку, она будет другой.
 */
@Service
public class TransferFeeQueryService {

    private static final int AMOUNT_SCALE = 4;
    private static final int MAX_INTEGER_DIGITS = 15;

    private final AccountService accounts;
    private final CurrencyRepository currencies;
    private final TransferFeeCalculator fees;

    public TransferFeeQueryService(AccountService accounts, CurrencyRepository currencies,
                                   TransferFeeCalculator fees) {
        this.accounts = accounts;
        this.currencies = currencies;
        this.fees = fees;
    }

    /** 404 без счёта, 403 на чужом счёте: те же правила, что при чтении баланса. */
    public TransferFeeResponse preview(UUID accountId, UUID userId, BigDecimal amount) {
        Account account = accounts.getOwnedAccount(accountId, userId);
        // long: у чисел вида 1e2147483647 разность не должна переполнить int
        if (amount == null || amount.signum() <= 0
                || (long) amount.precision() - amount.scale() > MAX_INTEGER_DIGITS) {
            throw new InvalidFeeAmountException();
        }
        Currency currency = currencies.findById(account.getCurrency())
                .orElseThrow(() -> new UnsupportedCurrencyException(account.getCurrency()));
        currency.requirePrecision(amount);

        BigDecimal normalized = amount.setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY);
        BigDecimal fee = fees.fee(normalized, currency.getCode(), currency.getMinorUnits());
        return new TransferFeeResponse(normalized, currency.getCode(), fee, normalized.add(fee));
    }
}
