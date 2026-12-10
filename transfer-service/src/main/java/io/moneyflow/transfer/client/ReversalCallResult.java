package io.moneyflow.transfer.client;

/**
 * Итог обращения к account-service за возвратом с точки зрения оркестратора. Исключений наружу клиент не бросает.
 * В отличие от перевода здесь нет «ожидающего» состояния: перевод остаётся {@code COMPLETED}, пока возврат не
 * подтверждён, а клиент повторяет запрос сам (account-service идемпотентен по {@code transferId}).
 */
public sealed interface ReversalCallResult {

    /** 201 или 200: возврат выполнен (или уже был выполнен ранее). */
    record Completed(InternalReversalResult result) implements ReversalCallResult {
    }

    /**
     * Бизнес-отказ account-service (409 {@code REVERSAL_INSUFFICIENT_FUNDS} или {@code REVERSAL_WINDOW_EXPIRED}).
     * Повторять сразу бессмысленно, деньги не двигались, перевод остаётся {@code COMPLETED}.
     */
    record Rejected(String code) implements ReversalCallResult {
    }

    /** account-service не ответил определённо (5xx, таймаут, сеть), попытки исчерпаны. */
    record Unavailable(String detail) implements ReversalCallResult {
    }

    /** Ошибка конфигурации, рассинхрон или баг: неверный токен, 400, 403, 404, неизвестный код, нечитаемый ответ. */
    record UpstreamError(String detail) implements ReversalCallResult {
    }
}
