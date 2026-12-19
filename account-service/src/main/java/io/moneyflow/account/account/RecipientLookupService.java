package io.moneyflow.account.account;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Поиск счёта получателя по почте и валюте. Один запрос к базе и в случае «нет пользователя», и в случае «нет счёта
 * в валюте» (соединение пользователей и счетов), поэтому по времени ответы тоже не различаются. Если у пользователя
 * несколько счетов в валюте, берётся самый старый (по времени открытия, затем по id): результат один и стабильный.
 */
@Service
public class RecipientLookupService {

    static final int MAX_EMAIL_LENGTH = 255;
    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");
    /** Грубая проверка вида: что-то@что-то без пробелов. Существование адреса она не проверяет. */
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+$");

    private final AccountRepository accounts;

    public RecipientLookupService(AccountRepository accounts) {
        this.accounts = accounts;
    }

    /** @throws InvalidLookupParameterException параметры неверного вида (раньше обращения к базе) */
    @Transactional(readOnly = true)
    public Optional<Account> find(String email, String currency) {
        String normalizedEmail = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        if (normalizedEmail.isEmpty() || normalizedEmail.length() > MAX_EMAIL_LENGTH
                || !EMAIL.matcher(normalizedEmail).matches()) {
            throw new InvalidLookupParameterException("email must be a valid address up to " + MAX_EMAIL_LENGTH
                    + " characters");
        }
        if (currency == null || !CURRENCY.matcher(currency).matches()) {
            throw new InvalidLookupParameterException("currency must be a 3-letter uppercase ISO code");
        }
        List<Account> found = accounts.findByOwnerEmailAndCurrency(normalizedEmail, currency, PageRequest.of(0, 1));
        return found.stream().findFirst();
    }
}
