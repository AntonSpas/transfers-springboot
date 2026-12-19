package io.moneyflow.account.account;

import java.util.UUID;

/**
 * Результат поиска получателя. Намеренно только то, что нужно для перевода: счёт и его валюта. Ни остатка,
 * ни почты, ни имени, ни id владельца здесь нет и быть не должно.
 */
public record RecipientLookupResponse(UUID accountId, String currency) {

    static RecipientLookupResponse from(Account account) {
        return new RecipientLookupResponse(account.getId(), account.getCurrency());
    }
}
