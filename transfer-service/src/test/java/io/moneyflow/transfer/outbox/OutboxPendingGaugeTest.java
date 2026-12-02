package io.moneyflow.transfer.outbox;

import io.micrometer.core.instrument.MeterRegistry;
import io.moneyflow.events.EventTypes;
import io.moneyflow.transfer.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Метрика {@code outbox.pending} из общего реестра приложения на настоящем PostgreSQL: считаются только
 * неотправленные и незапаркованные события, значение читается из базы при каждом обращении. Метрика глобальная,
 * а база общая с другими тестами, поэтому таблица очищается до и после каждого теста.
 */
class OutboxPendingGaugeTest extends IntegrationTestBase {

    @Autowired
    private OutboxRepository repository;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void cleanOutbox() {
        jdbc.update("delete from outbox_events");
    }

    @Test
    void isZeroWhenThereAreNoEvents() {
        assertThat(pending()).isZero();
    }

    @Test
    void countsOnlyUnpublishedAndNotParkedEvents() {
        repository.saveAndFlush(newEvent());
        repository.saveAndFlush(newEvent());

        OutboxEvent published = newEvent();
        published.markPublished(now());
        repository.saveAndFlush(published);

        OutboxEvent parked = newEvent();
        parked.recordPublishFailure("too large", 1, now());
        repository.saveAndFlush(parked);

        assertThat(pending()).isEqualTo(2);
    }

    @Test
    void followsTheDatabaseAfterPublication() {
        OutboxEvent event = repository.saveAndFlush(newEvent());
        assertThat(pending()).isEqualTo(1);

        jdbc.update("update outbox_events set published_at = now() where id = ?", event.getId());

        assertThat(pending()).isZero();
    }

    private double pending() {
        return meterRegistry.get(OutboxPublisher.PENDING_METRIC).gauge().value();
    }

    private static OutboxEvent newEvent() {
        return OutboxEvent.create(UUID.randomUUID(), UUID.randomUUID(), EventTypes.TRANSFER_COMPLETED,
                "{\"k\":\"v\"}", now());
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
