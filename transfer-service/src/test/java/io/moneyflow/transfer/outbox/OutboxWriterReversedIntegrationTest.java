package io.moneyflow.transfer.outbox;

import io.moneyflow.events.EventTypes;
import io.moneyflow.events.TransferReversedEvent;
import io.moneyflow.transfer.support.IntegrationTestBase;
import io.moneyflow.transfer.transfer.Transfer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Запись события {@code TransferReversed}: содержимое, JSONB как объект, откат и запрет записи вне транзакции. */
class OutboxWriterReversedIntegrationTest extends IntegrationTestBase {

    @Autowired
    private OutboxWriter writer;
    @Autowired
    private OutboxRepository repository;
    @Autowired
    private PlatformTransactionManager txManager;
    @Autowired
    private JdbcTemplate jdbc;

    private TransactionTemplate tx;
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(txManager);
    }

    private Transfer reversedTransfer() {
        Transfer t = Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10.5000"), "USD", now.minusSeconds(10));
        t.complete(now.minusSeconds(5), new BigDecimal("0.1100"));
        t.reverse(now.minusSeconds(1));
        return t;
    }

    private int countFor(UUID aggregateId) {
        return jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ?", Integer.class,
                aggregateId);
    }

    @Test
    void reversedEventIsStoredWithTheContractPayload() throws Exception {
        Transfer transfer = reversedTransfer();
        UUID toOwner = UUID.randomUUID();

        UUID eventId = tx.execute(status -> writer.writeTransferReversed(transfer, toOwner, now));

        OutboxEvent stored = repository.findById(eventId).orElseThrow();
        assertThat(stored.getAggregateId()).isEqualTo(transfer.getId());
        assertThat(stored.getType()).isEqualTo(EventTypes.TRANSFER_REVERSED);
        assertThat(stored.getCreatedAt()).isEqualTo(now);
        assertThat(stored.getPublishedAt()).isNull();
        TransferReversedEvent event = objectMapper.readValue(stored.getPayload(), TransferReversedEvent.class);
        assertThat(event.eventId()).isEqualTo(eventId);
        assertThat(event.transferId()).isEqualTo(transfer.getId());
        assertThat(event.initiatorId()).isEqualTo(transfer.getInitiatorId());
        assertThat(event.fromAccountId()).isEqualTo(transfer.getFromAccountId());
        assertThat(event.toAccountId()).isEqualTo(transfer.getToAccountId());
        assertThat(event.amount()).isEqualByComparingTo("10.5");
        assertThat(event.fee()).isEqualByComparingTo("0.11");
        assertThat(event.currency()).isEqualTo("USD");
        assertThat(event.occurredAt()).isEqualTo(now);
        assertThat(event.toOwnerId()).isEqualTo(toOwner);
        assertThat(jdbc.queryForObject("select jsonb_typeof(payload) from outbox_events where id = ?", String.class,
                eventId)).isEqualTo("object");
    }

    @Test
    void ownerIsOptional() throws Exception {
        Transfer transfer = reversedTransfer();

        UUID eventId = tx.execute(status -> writer.writeTransferReversed(transfer, null, now));

        TransferReversedEvent event = objectMapper.readValue(
                repository.findById(eventId).orElseThrow().getPayload(), TransferReversedEvent.class);
        assertThat(event.toOwnerId()).isNull();
    }

    @Test
    void transferThatIsNotReversed_isRejected() {
        Transfer completed = Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10"), "USD", now);
        completed.complete(now);

        assertThatThrownBy(() -> tx.executeWithoutResult(
                status -> writer.writeTransferReversed(completed, UUID.randomUUID(), now)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(countFor(completed.getId())).isZero();
    }

    @Test
    void rollbackRemovesTheEvent() {
        Transfer transfer = reversedTransfer();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            writer.writeTransferReversed(transfer, UUID.randomUUID(), now);
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(countFor(transfer.getId())).isZero();
    }

    @Test
    void writingOutsideATransactionIsRefused() {
        Transfer transfer = reversedTransfer();

        assertThatThrownBy(() -> writer.writeTransferReversed(transfer, UUID.randomUUID(), now))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(countFor(transfer.getId())).isZero();
    }
}
