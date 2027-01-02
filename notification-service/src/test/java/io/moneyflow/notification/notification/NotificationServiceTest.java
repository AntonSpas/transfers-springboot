package io.moneyflow.notification.notification;

import io.moneyflow.events.TransferCompletedEvent;
import io.moneyflow.events.TransferFailedEvent;
import io.moneyflow.notification.notification.NotificationService.Outcome;
import io.moneyflow.notification.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Сервис на настоящем PostgreSQL: получатели, тексты и дедупликация по {@code (eventId, пользователь)}. */
class NotificationServiceTest extends IntegrationTestBase {

    @Autowired
    private NotificationService service;
    @Autowired
    private NotificationRepository repository;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM notifications");
    }

    private static TransferCompletedEvent completed(UUID eventId, UUID initiatorId, UUID toOwnerId) {
        return new TransferCompletedEvent(eventId, UUID.randomUUID(), initiatorId, UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("100.50"), "EUR", Instant.now(), toOwnerId, null);
    }

    private static TransferFailedEvent failed(UUID eventId, UUID initiatorId, String reason) {
        return new TransferFailedEvent(eventId, UUID.randomUUID(), initiatorId, UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("25.00"), "EUR", reason, Instant.now());
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM notifications", Integer.class);
    }

    @Test
    void completedEventCreatesNotificationForRecipientAndForSender() {
        UUID eventId = UUID.randomUUID();
        UUID initiator = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);

        Outcome outcome = service.handle(completed(eventId, initiator, recipient));

        assertThat(outcome).isEqualTo(Outcome.CREATED);
        assertThat(count()).isEqualTo(2);
        List<Notification> list = repository.findBySourceEventId(eventId);
        assertThat(list).extracting(Notification::getType)
                .containsExactly(NotificationType.TRANSFER_COMPLETED, NotificationType.TRANSFER_SENT);
        Notification toRecipient = list.get(0);
        assertThat(toRecipient.getUserId()).isEqualTo(recipient);
        assertThat(toRecipient.getMessage()).isEqualTo("Вам поступил перевод 100,50\u00a0€");
        assertThat(toRecipient.getStatus()).isEqualTo(NotificationStatus.NEW);
        assertThat(toRecipient.getSentAt()).isNull();
        assertThat(toRecipient.getCreatedAt()).isBetween(before, Instant.now());
        Notification toSender = list.get(1);
        assertThat(toSender.getUserId()).isEqualTo(initiator);
        assertThat(toSender.getMessage()).isEqualTo("Перевод 100,50\u00a0€ выполнен");
        assertThat(toSender.getStatus()).isEqualTo(NotificationStatus.NEW);
    }

    @Test
    void senderMessageMentionsFeeOnlyWhenThereIsOne() {
        UUID free = UUID.randomUUID();
        UUID paid = UUID.randomUUID();
        UUID sender = UUID.randomUUID();

        service.handle(completed(free, sender, UUID.randomUUID()));
        service.handle(new TransferCompletedEvent(paid, UUID.randomUUID(), sender, UUID.randomUUID(),
                UUID.randomUUID(), new BigDecimal("100.50"), "EUR", Instant.now(), UUID.randomUUID(),
                new BigDecimal("1.50")));

        assertThat(sentMessage(free)).isEqualTo("Перевод 100,50\u00a0€ выполнен");
        assertThat(sentMessage(paid)).isEqualTo("Перевод 100,50\u00a0€ выполнен, комиссия 1,50\u00a0€");
    }

    private String sentMessage(UUID eventId) {
        return repository.findBySourceEventId(eventId).stream()
                .filter(n -> n.getType() == NotificationType.TRANSFER_SENT)
                .findFirst().orElseThrow().getMessage();
    }

    /** Решение автора: перевод между своими счетами даёт одно уведомление, как отправителю. */
    @Test
    void transferBetweenOwnAccountsCreatesOneNotificationAsSender() {
        UUID eventId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();

        Outcome outcome = service.handle(completed(eventId, owner, owner));

        assertThat(outcome).isEqualTo(Outcome.CREATED);
        List<Notification> list = repository.findBySourceEventId(eventId);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getUserId()).isEqualTo(owner);
        assertThat(list.get(0).getType()).isEqualTo(NotificationType.TRANSFER_SENT);
        assertThat(list.get(0).getMessage()).isEqualTo("Перевод 100,50\u00a0€ выполнен");
    }

    @Test
    void failedEventCreatesNotificationForInitiator() {
        UUID eventId = UUID.randomUUID();
        UUID initiator = UUID.randomUUID();

        Outcome outcome = service.handle(failed(eventId, initiator, "INSUFFICIENT_FUNDS"));

        assertThat(outcome).isEqualTo(Outcome.CREATED);
        Notification n = repository.findBySourceEventId(eventId).getFirst();
        assertThat(n.getUserId()).isEqualTo(initiator);
        assertThat(n.getType()).isEqualTo(NotificationType.TRANSFER_FAILED);
        assertThat(n.getMessage()).isEqualTo("Перевод 25,00\u00a0€ не выполнен: недостаточно средств");
        assertThat(n.getStatus()).isEqualTo(NotificationStatus.NEW);
    }

    @Test
    void failedEventWithUnknownReasonDoesNotShowTheCode() {
        UUID eventId = UUID.randomUUID();

        service.handle(failed(eventId, UUID.randomUUID(), "ACCOUNT_CLOSED"));

        assertThat(repository.findBySourceEventId(eventId).getFirst().getMessage())
                .isEqualTo("Перевод 25,00\u00a0€ не выполнен: банк отклонил перевод");
    }

    @Test
    void repeatedCompletedEventDoesNotCreateMoreNotificationsAndDoesNotFail() {
        UUID eventId = UUID.randomUUID();
        UUID initiator = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        service.handle(completed(eventId, initiator, recipient));

        Outcome second = service.handle(completed(eventId, initiator, recipient));

        assertThat(second).isEqualTo(Outcome.DUPLICATE);
        assertThat(count()).isEqualTo(2);
    }

    /** Сбой между двумя вставками невозможен (одна транзакция), но схема всё равно должна добирать недостающее. */
    @Test
    void redeliveryCompletesAMissingNotificationWithoutDuplicatingTheExistingOne() {
        UUID eventId = UUID.randomUUID();
        UUID initiator = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        jdbc.update("INSERT INTO notifications (id, user_id, type, message, source_event_id) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(), recipient, "TRANSFER_COMPLETED", "Вам поступил перевод 100,50\u00a0€", eventId);

        Outcome outcome = service.handle(completed(eventId, initiator, recipient));

        assertThat(outcome).isEqualTo(Outcome.CREATED);
        assertThat(repository.findBySourceEventId(eventId)).hasSize(2);
    }

    @Test
    void repeatedFailedEventDoesNotCreateSecondNotificationAndDoesNotFail() {
        UUID eventId = UUID.randomUUID();
        UUID initiator = UUID.randomUUID();
        service.handle(failed(eventId, initiator, "INSUFFICIENT_FUNDS"));

        Outcome second = service.handle(failed(eventId, initiator, "INSUFFICIENT_FUNDS"));

        assertThat(second).isEqualTo(Outcome.DUPLICATE);
        assertThat(count()).isEqualTo(1);
    }

    /** Событие старого формата (без toOwnerId): получателя нет, но отправитель известен. */
    @Test
    void completedEventWithoutRecipientNotifiesOnlyTheSender() {
        UUID eventId = UUID.randomUUID();
        UUID initiator = UUID.randomUUID();

        Outcome outcome = service.handle(completed(eventId, initiator, null));

        assertThat(outcome).isEqualTo(Outcome.CREATED);
        List<Notification> list = repository.findBySourceEventId(eventId);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getUserId()).isEqualTo(initiator);
        assertThat(list.get(0).getType()).isEqualTo(NotificationType.TRANSFER_SENT);
    }

    @Test
    void completedEventWithoutAnyAddresseeCreatesNothing() {
        Outcome outcome = service.handle(completed(UUID.randomUUID(), null, null));

        assertThat(outcome).isEqualTo(Outcome.NO_RECIPIENT);
        assertThat(count()).isZero();
    }

    @Test
    void completedEventWithoutSenderNotifiesOnlyTheRecipient() {
        UUID eventId = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();

        service.handle(completed(eventId, null, recipient));

        List<Notification> list = repository.findBySourceEventId(eventId);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getUserId()).isEqualTo(recipient);
        assertThat(list.get(0).getType()).isEqualTo(NotificationType.TRANSFER_COMPLETED);
    }

    @Test
    void differentEventsCreateSeparateNotifications() {
        UUID recipient = UUID.randomUUID();

        service.handle(completed(UUID.randomUUID(), UUID.randomUUID(), recipient));
        service.handle(completed(UUID.randomUUID(), UUID.randomUUID(), recipient));

        assertThat(count()).isEqualTo(4);
    }
}
