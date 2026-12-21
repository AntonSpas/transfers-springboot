package io.moneyflow.notification.notification;

import io.moneyflow.events.EventTypes;
import io.moneyflow.events.TransferReversedEvent;
import io.moneyflow.notification.consumer.EventParseException;
import io.moneyflow.notification.consumer.TransferEventsListener;
import io.moneyflow.notification.notification.NotificationService.Outcome;
import io.moneyflow.notification.support.IntegrationTestBase;
import io.moneyflow.notification.support.TestEvents;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Возврат перевода на настоящем PostgreSQL: получатель, текст, дедупликация, миграция V3 и путь через слушатель. */
class TransferReversedNotificationTest extends IntegrationTestBase {

    @Autowired
    private NotificationService service;
    @Autowired
    private NotificationRepository repository;
    @Autowired
    private TransferEventsListener listener;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM notifications");
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM notifications", Integer.class);
    }

    @Test
    void reversedEventNotifiesTheRecipientOfTheOriginalTransfer() {
        UUID eventId = UUID.randomUUID();
        UUID initiator = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();

        Outcome outcome = service.handle(TestEvents.reversed(eventId, initiator, recipient));

        assertThat(outcome).isEqualTo(Outcome.CREATED);
        assertThat(count()).isEqualTo(1);
        Notification n = repository.findBySourceEventId(eventId).getFirst();
        assertThat(n.getUserId()).as("получатель, а не инициатор возврата").isEqualTo(recipient);
        assertThat(n.getType()).isEqualTo(NotificationType.TRANSFER_REVERSED);
        assertThat(n.getMessage()).isEqualTo(TestEvents.REVERSED_MESSAGE);
        assertThat(n.getStatus()).isEqualTo(NotificationStatus.NEW);
    }

    @Test
    void repeatedEventDoesNotDuplicateTheNotification() {
        TransferReversedEvent event = TestEvents.reversed(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        assertThat(service.handle(event)).isEqualTo(Outcome.CREATED);
        assertThat(service.handle(event)).isEqualTo(Outcome.DUPLICATE);

        assertThat(count()).isEqualTo(1);
    }

    @Test
    void eventWithoutRecipientCreatesNothing() {
        Outcome outcome = service.handle(TestEvents.reversed(UUID.randomUUID(), UUID.randomUUID(), null));

        assertThat(outcome).isEqualTo(Outcome.NO_RECIPIENT);
        assertThat(count()).isZero();
    }

    @Test
    void eventWithoutRequiredDataIsRejectedAsParseError() {
        TransferReversedEvent noAmount = new TransferReversedEvent(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, BigDecimal.ONE, "EUR", null,
                UUID.randomUUID());

        assertThatThrownBy(() -> service.handle(noAmount)).isInstanceOf(EventParseException.class);
        assertThat(count()).isZero();
    }

    @Test
    void reversedAndCompletedEventsOfOneTransferAreSeparateNotifications() {
        UUID recipient = UUID.randomUUID();
        service.handle(TestEvents.completed(UUID.randomUUID(), UUID.randomUUID(), recipient));
        service.handle(TestEvents.reversed(UUID.randomUUID(), UUID.randomUUID(), recipient));

        assertThat(count()).isEqualTo(3);
        assertThat(jdbc.queryForList("SELECT type FROM notifications ORDER BY type", String.class))
                .containsExactly("TRANSFER_COMPLETED", "TRANSFER_REVERSED", "TRANSFER_SENT");
    }

    @Test
    void listenerHandlesTheMessageSerializedLikeTheProducer() throws Exception {
        TransferReversedEvent event = TestEvents.reversed(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        listener.onMessage(TestEvents.record(EventTypes.TRANSFER_REVERSED, event.transferId().toString(),
                objectMapper.writeValueAsString(event)));
        // доставка повторяется: дубля нет
        listener.onMessage(TestEvents.record(EventTypes.TRANSFER_REVERSED, event.transferId().toString(),
                objectMapper.writeValueAsString(event)));

        assertThat(count()).isEqualTo(1);
        assertThat(repository.findBySourceEventId(event.eventId()).getFirst().getUserId())
                .isEqualTo(event.toOwnerId());
    }

    @Test
    void schemaAcceptsTheNewTypeAndStillRejectsUnknownOnes() {
        jdbc.update("INSERT INTO notifications (id, user_id, type, message, source_event_id) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(), UUID.randomUUID(), "TRANSFER_REVERSED", "m", UUID.randomUUID());

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO notifications (id, user_id, type, message, source_event_id) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(), UUID.randomUUID(), "TRANSFER_CANCELLED", "m", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_notifications_type");
    }
}
