package io.moneyflow.account.account;

import java.util.UUID;

/**
 * Результат поиска получателя: счёт, его валюта и сокращённое имя владельца («Анна П.»), чтобы отправитель мог
 * заметить опечатку в почте. Ни остатка, ни почты, ни полной фамилии, ни id владельца здесь нет и быть не должно.
 *
 * @param recipientName {@code null} у пользователей без имени
 */
public record RecipientLookupResponse(UUID accountId, String currency, String recipientName) {

    static RecipientLookupResponse from(Account account, String recipientName) {
        return new RecipientLookupResponse(account.getId(), account.getCurrency(), recipientName);
    }

    // имя не должно попадать в логи
    @Override
    public String toString() {
        return "RecipientLookupResponse[accountId=" + accountId + ", currency=" + currency + "]";
    }
}
