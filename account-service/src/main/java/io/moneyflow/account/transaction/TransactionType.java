package io.moneyflow.account.transaction;

/**
 * Значения совпадают с CHECK chk_acc_tx_type (V1, расширен в V6). Возврат перевода: {@code REVERSAL_DEBIT} списывает
 * у получателя, {@code REVERSAL_CREDIT} зачисляет отправителю; длина имени не больше 20 (колонка VARCHAR(20)).
 */
public enum TransactionType {
    DEPOSIT,
    TRANSFER_DEBIT,
    TRANSFER_CREDIT,
    REVERSAL_DEBIT,
    REVERSAL_CREDIT
}
