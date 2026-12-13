package io.moneyflow.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Выполненный перевод возвращён: получатель вернул {@code amount}, отправитель получил обратно {@code amount + fee}
 * (комиссия возвращается целиком). Публикуется один раз на перевод, после {@link TransferCompletedEvent} того же
 * перевода (тот же ключ партиции {@code transferId}, порядок сохраняется).
 *
 * @param eventId       уникальный id события (идемпотентность консьюмера); равен id записи в outbox_events
 * @param transferId    id перевода
 * @param initiatorId   пользователь, инициировавший перевод и его возврат (владелец счёта списания)
 * @param fromAccountId счёт, на который деньги вернулись (счёт списания исходного перевода)
 * @param toAccountId   счёт, с которого деньги вернулись (счёт зачисления исходного перевода)
 * @param amount        сумма исходного перевода, которую вернул получатель (положительная)
 * @param fee           комиссия исходного перевода, возвращённая отправителю; {@code null} при создании заменяется
 *                      нулём, поэтому {@link #fee()} никогда не {@code null}
 * @param currency      код валюты ISO 4217
 * @param occurredAt    момент возврата
 * @param toOwnerId     владелец счёта зачисления исходного перевода, то есть тот, с кого сумма вернулась (кого
 *                      уведомить). Необязательное поле: если account-service его не сообщил, оно {@code null}
 */
public record TransferReversedEvent(
        UUID eventId,
        UUID transferId,
        UUID initiatorId,
        UUID fromAccountId,
        UUID toAccountId,
        BigDecimal amount,
        BigDecimal fee,
        String currency,
        Instant occurredAt,
        UUID toOwnerId) {

    public TransferReversedEvent {
        if (fee == null) {
            fee = BigDecimal.ZERO;
        }
    }
}
