package io.moneyflow.assistant.diagnosis;

/** Коды диагноза. Порядок объявления совпадает с порядком проверки: берётся первый подходящий. */
public enum DiagnosisCode {
    MONEY_MOVED_STATUS_PENDING,
    PENDING_RETRY_EXHAUSTED,
    PENDING_IN_PROGRESS,
    REVERSAL_DONE_STATUS_COMPLETED,
    REVERSED_WITHOUT_JOURNAL,
    FEE_MISMATCH,
    INSUFFICIENT_DATA,
    EVENT_PARKED,
    EVENT_NOT_PUBLISHED,
    NOTIFICATION_MISSING,
    NOTIFICATION_FAILED,
    NOTIFICATION_NOT_SENT,
    TRANSFER_FAILED,
    OK,
    /** Не из таблицы кодов и модели не предлагается: её ответ дважды не прошёл проверку. */
    UNVERIFIED
}
