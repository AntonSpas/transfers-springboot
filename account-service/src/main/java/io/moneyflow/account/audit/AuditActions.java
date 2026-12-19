package io.moneyflow.account.audit;

/** Значения audit_log.action. Дополняется по мере появления операций. */
public final class AuditActions {

    public static final String CREATE_ACCOUNT = "CREATE_ACCOUNT";
    public static final String DEPOSIT = "DEPOSIT";
    public static final String TRANSFER = "TRANSFER";
    public static final String REVERSAL = "REVERSAL";
    /** Повторно предъявлен уже использованный refresh-токен: семейство отозвано. */
    public static final String REFRESH_TOKEN_REUSE = "REFRESH_TOKEN_REUSE";
    /** Семейство refresh-токенов отозвано по просьбе пользователя (выход). */
    public static final String REFRESH_TOKEN_REVOKE = "REFRESH_TOKEN_REVOKE";

    private AuditActions() {
    }
}
