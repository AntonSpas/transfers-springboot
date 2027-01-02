package io.moneyflow.notification.notification;

import io.moneyflow.events.TransferCompletedEvent;
import io.moneyflow.events.TransferFailedEvent;
import io.moneyflow.events.TransferReversedEvent;
import io.moneyflow.notification.consumer.EventParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Превращает событие перевода в уведомление. Один вызов = одна транзакция БД: смещение Kafka коммитится
 * только после её успеха, а повторная доставка того же события отсекается по {@code UNIQUE (source_event_id, user_id)}.
 *
 * <p>Событие без обязательных данных отклоняется {@link EventParseException} (сразу в DLT). Разбор сообщения
 * проверяет те же поля раньше; здесь это страховка, чтобы дефект данных не превратился в {@code NullPointerException},
 * который считается багом и повторяется.
 *
 * <p>Одно событие даёт не больше одного уведомления на пользователя ({@code UNIQUE (source_event_id, user_id)}, V4).
 * Об успехе уведомляются получатель ({@code toOwnerId}) и отправитель ({@code initiatorId}), о неудаче и о возврате
 * по одному адресату (инициатор и получатель соответственно).
 */
@Service
public class NotificationService {

    /** Что произошло с событием; потребитель на результат не опирается, он нужен логам и тестам. */
    public enum Outcome {
        /** Создано хотя бы одно уведомление. */
        CREATED,
        /** Все уведомления по событию уже есть (повторная доставка), ничего не изменено. */
        DUPLICATE,
        /** Адресата нет (у события нет ни {@code toOwnerId}, ни {@code initiatorId}), уведомление не создаётся. */
        NO_RECIPIENT
    }

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository repository;
    private final Clock clock;

    public NotificationService(NotificationRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * Успешный перевод: получатель ({@code toOwnerId}) узнаёт о поступлении, отправитель ({@code initiatorId}) о том, что
     * перевод выполнен (с комиссией, если она есть). Если отправитель и получатель один пользователь (перевод между своими
     * счетами), уведомление одно, как отправителю: «поступил перевод» человеку, который перевёл сам себе, только запутало бы.
     * События старого формата без {@code toOwnerId} дают только уведомление отправителю; без обоих адресатов уведомлений нет.
     *
     * @return {@code CREATED}, если создано хотя бы одно уведомление; {@code DUPLICATE}, если все уже были
     *         (повторная доставка); {@code NO_RECIPIENT}, если уведомлять некого
     */
    @Transactional
    public Outcome handle(TransferCompletedEvent event) {
        require(event, "event");
        if (event.toOwnerId() == null && event.initiatorId() == null) {
            // Контракт только расширяется: события до появления toOwnerId его не содержат. Это не ошибка.
            log.info("Событие {} (перевод {}) без toOwnerId и initiatorId: уведомлять некого",
                    event.eventId(), event.transferId());
            return Outcome.NO_RECIPIENT;
        }
        require(event.eventId(), "eventId");
        require(event.amount(), "amount");
        requireText(event.currency(), "currency");
        boolean created = false;
        boolean selfTransfer = event.initiatorId() != null && event.initiatorId().equals(event.toOwnerId());
        if (event.toOwnerId() != null && !selfTransfer) {
            created |= create(event.eventId(), event.toOwnerId(), NotificationType.TRANSFER_COMPLETED,
                    NotificationMessages.transferCompleted(event.amount(), event.currency())) == Outcome.CREATED;
        }
        if (event.initiatorId() != null) {
            created |= create(event.eventId(), event.initiatorId(), NotificationType.TRANSFER_SENT,
                    NotificationMessages.transferSent(event.amount(), event.currency(), event.fee())) == Outcome.CREATED;
        }
        return created ? Outcome.CREATED : Outcome.DUPLICATE;
    }

    @Transactional
    public Outcome handle(TransferFailedEvent event) {
        require(event, "event");
        require(event.eventId(), "eventId");
        require(event.initiatorId(), "initiatorId");
        require(event.amount(), "amount");
        requireText(event.currency(), "currency");
        requireText(event.reason(), "reason");
        return create(event.eventId(), event.initiatorId(), NotificationType.TRANSFER_FAILED,
                NotificationMessages.transferFailed(event.amount(), event.currency(), event.reason()));
    }

    /**
     * Возврат перевода: получатель исходного перевода ({@code toOwnerId}) узнаёт, что сумма списана обратно,
     * отправитель ({@code initiatorId}) о том, что деньги вернулись к нему (вместе с комиссией, если она была).
     * При переводе между своими счетами уведомление одно, как отправителю. События без {@code toOwnerId} дают
     * только уведомление отправителю; без обоих адресатов уведомлений нет.
     */
    @Transactional
    public Outcome handle(TransferReversedEvent event) {
        require(event, "event");
        if (event.toOwnerId() == null && event.initiatorId() == null) {
            log.info("Событие {} (возврат перевода {}) без toOwnerId и initiatorId: уведомлять некого",
                    event.eventId(), event.transferId());
            return Outcome.NO_RECIPIENT;
        }
        require(event.eventId(), "eventId");
        require(event.amount(), "amount");
        requireText(event.currency(), "currency");
        boolean created = false;
        boolean selfTransfer = event.initiatorId() != null && event.initiatorId().equals(event.toOwnerId());
        if (event.toOwnerId() != null && !selfTransfer) {
            created |= create(event.eventId(), event.toOwnerId(), NotificationType.TRANSFER_REVERSED,
                    NotificationMessages.transferReversed(event.amount(), event.currency())) == Outcome.CREATED;
        }
        if (event.initiatorId() != null) {
            created |= create(event.eventId(), event.initiatorId(), NotificationType.TRANSFER_REVERSED,
                    NotificationMessages.transferReturned(event.amount(), event.currency(), event.fee()))
                    == Outcome.CREATED;
        }
        return created ? Outcome.CREATED : Outcome.DUPLICATE;
    }

    private Outcome create(UUID eventId, UUID userId, NotificationType type, String message) {
        Instant createdAt = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        int inserted = repository.insertIfAbsent(UUID.randomUUID(), userId, type.name(), message, eventId, createdAt);
        if (inserted == 0) {
            log.info("Событие {} уже обработано (повторная доставка), уведомление не дублируется", eventId);
            return Outcome.DUPLICATE;
        }
        log.debug("Создано уведомление {} для пользователя {} по событию {}", type, userId, eventId);
        return Outcome.CREATED;
    }

    private static void require(Object value, String field) {
        if (value == null) {
            throw new EventParseException("Нет обязательного поля события: " + field);
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new EventParseException("Нет обязательного поля события: " + field);
        }
    }
}
