package io.moneyflow.transfer.transfer;

/**
 * Итог запроса на возврат: сам перевод и признак, что возврат выполнен именно этим запросом
 * ({@code false} для повтора: перевод уже был {@code REVERSED}).
 */
public record ReversalResult(Transfer transfer, boolean performed) {
}
