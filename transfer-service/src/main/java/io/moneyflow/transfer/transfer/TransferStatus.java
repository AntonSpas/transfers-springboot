package io.moneyflow.transfer.transfer;

/**
 * Статус перевода. Из {@link #PENDING} возможен переход только в {@link #COMPLETED} или {@link #FAILED}.
 * Из {@link #COMPLETED} возможен единственный переход в {@link #REVERSED} (возврат). {@link #FAILED} и
 * {@link #REVERSED} финальные.
 */
public enum TransferStatus {
    PENDING,
    COMPLETED,
    FAILED,
    REVERSED
}
