package io.moneyflow.notification.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.moneyflow.notification.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Схема после V4: уникальность по паре (событие, пользователь) и тип TRANSFER_SENT. */
class NotificationSenderSchemaTest extends IntegrationTestBase {

    private static final String INSERT =
            "INSERT INTO notifications (id, user_id, type, message, source_event_id) VALUES (?, ?, ?, ?, ?)";

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void oneEventMayHaveNotificationsForDifferentUsers() {
        UUID eventId = UUID.randomUUID();

        jdbc.update(INSERT, UUID.randomUUID(), UUID.randomUUID(), "TRANSFER_COMPLETED", "m", eventId);
        jdbc.update(INSERT, UUID.randomUUID(), UUID.randomUUID(), "TRANSFER_SENT", "m", eventId);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE source_event_id = ?",
                Integer.class, eventId)).isEqualTo(2);
    }

    @Test
    void sameEventAndSameUserIsStillRejected() {
        UUID eventId = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        jdbc.update(INSERT, UUID.randomUUID(), user, "TRANSFER_SENT", "m", eventId);

        assertThatThrownBy(() -> jdbc.update(INSERT, UUID.randomUUID(), user, "TRANSFER_COMPLETED", "m", eventId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_notifications_source_event_user");
    }

    @Test
    void newTypeIsAcceptedAndUnknownOnesAreRejected() {
        jdbc.update(INSERT, UUID.randomUUID(), UUID.randomUUID(), "TRANSFER_SENT", "m", UUID.randomUUID());

        assertThatThrownBy(() -> jdbc.update(INSERT, UUID.randomUUID(), UUID.randomUUID(), "TRANSFER_SENDER", "m",
                UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_notifications_type");
    }

    @Test
    void everyJavaTypeIsAllowedByTheDatabase() {
        for (NotificationType type : NotificationType.values()) {
            jdbc.update(INSERT, UUID.randomUUID(), UUID.randomUUID(), type.name(), "m", UUID.randomUUID());
        }
    }

    @Test
    void lookupByEventStillUsesTheCompositeIndexOnTheLeadingColumn() {
        Integer indexes = jdbc.queryForObject("""
                SELECT count(*) FROM pg_indexes
                WHERE tablename = 'notifications' AND indexname = 'uq_notifications_source_event_user'
                  AND indexdef LIKE '%(source_event_id, user_id)%'
                """, Integer.class);

        assertThat(indexes).isEqualTo(1);
    }
}
