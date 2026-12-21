package io.moneyflow.account.account;

import io.moneyflow.account.common.ApiException;
import org.springframework.http.HttpStatus;

/**
 * 404 {@code RECIPIENT_NOT_FOUND}. Один и тот же ответ (код, текст, статус) и для «такой почты нет», и для «у этой почты
 * нет счёта в этой валюте»: по ответу нельзя отличить, зарегистрирован ли человек.
 */
public class RecipientNotFoundException extends ApiException {

    public RecipientNotFoundException() {
        super(HttpStatus.NOT_FOUND, "RECIPIENT_NOT_FOUND", "Recipient account not found");
    }
}
