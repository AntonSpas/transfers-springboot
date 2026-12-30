package io.moneyflow.transfer.transfer;

import io.moneyflow.transfer.client.AccountCallResult;
import io.moneyflow.transfer.client.AccountServiceClient;
import io.moneyflow.transfer.client.InternalTransferResult;
import io.moneyflow.transfer.outbox.OutboxWriter;
import io.moneyflow.transfer.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Колонка {@code transfers.to_owner_id} (миграция V6): ограничение и индекс в базе, поведение сущности и запись
 * владельца процессором. Процессор собран вручную над заглушкой клиента, чтобы не создавать второй контекст.
 */
class TransferToOwnerColumnTest extends IntegrationTestBase {

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired
    private TransferRepository repository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager txManager;
    @Autowired
    private OutboxWriter outboxWriter;

    private Transfer pending() {
        return Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10.5"), "USD", T0);
    }

    private UUID storedOwner(UUID transferId) {
        return jdbc.queryForObject("select to_owner_id from transfers where id = ?", UUID.class, transferId);
    }

    // ---------- сущность ----------

    @Test
    void completeStoresOwnerAndSecondCallDoesNotOverwriteIt() {
        Transfer t = pending();
        UUID owner = UUID.randomUUID();

        assertThat(t.getToOwnerId()).isNull();
        assertThat(t.complete(T0.plusSeconds(1), BigDecimal.ZERO, owner)).isTrue();
        assertThat(t.complete(T0.plusSeconds(2), BigDecimal.ZERO, UUID.randomUUID())).isFalse();

        assertThat(t.getToOwnerId()).isEqualTo(owner);
    }

    @Test
    void completeWithoutOwnerKeepsItNull() {
        Transfer t = pending();

        t.complete(T0.plusSeconds(1), new BigDecimal("0.11"));

        assertThat(t.getToOwnerId()).isNull();
    }

    @Test
    void failedAndPendingHaveNoOwner() {
        Transfer failed = pending();
        failed.fail("INSUFFICIENT_FUNDS", T0.plusSeconds(1));

        assertThat(failed.getToOwnerId()).isNull();
        assertThat(pending().getToOwnerId()).isNull();
    }

    // ---------- база ----------

    @Test
    void ownerIsPersistedAndKeptWhenTransferIsReversed() {
        Transfer t = pending();
        UUID owner = UUID.randomUUID();
        t.complete(T0.plusSeconds(1), BigDecimal.ZERO, owner);
        repository.saveAndFlush(t);
        assertThat(storedOwner(t.getId())).isEqualTo(owner);

        Transfer loaded = repository.findById(t.getId()).orElseThrow();
        loaded.reverse(T0.plusSeconds(5));
        repository.saveAndFlush(loaded);

        assertThat(storedOwner(t.getId())).isEqualTo(owner);
        assertThat(repository.findById(t.getId()).orElseThrow().getStatus()).isEqualTo(TransferStatus.REVERSED);
    }

    @Test
    void rowInsertedWithoutOwnerIsValidAsTransfersBeforeMigration() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into transfers (id, idempotency_key, initiator_id, from_account_id, to_account_id, "
                        + "amount, currency, status) values (?, ?, ?, ?, ?, 10.5, 'USD', 'COMPLETED')",
                id, "key-" + id, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        assertThat(storedOwner(id)).isNull();
        assertThat(repository.findById(id).orElseThrow().getToOwnerId()).isNull();
    }

    @Test
    void databaseRejectsOwnerOnPendingAndFailedTransfers() {
        Transfer t = repository.saveAndFlush(pending());

        assertThatThrownBy(() -> jdbc.update("update transfers set to_owner_id = ? where id = ?",
                UUID.randomUUID(), t.getId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_transfers_to_owner");

        Transfer failed = pending();
        failed.fail("INSUFFICIENT_FUNDS", T0.plusSeconds(1));
        repository.saveAndFlush(failed);
        assertThatThrownBy(() -> jdbc.update("update transfers set to_owner_id = ? where id = ?",
                UUID.randomUUID(), failed.getId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_transfers_to_owner");
    }

    @Test
    void partialIndexForIncomingListExists() {
        String definition = jdbc.queryForObject(
                "select indexdef from pg_indexes where tablename = 'transfers' and indexname = 'idx_transfers_to_owner_created'",
                String.class);

        assertThat(definition).contains("to_owner_id", "created_at DESC").contains("WHERE (to_owner_id IS NOT NULL)");
    }

    // ---------- процессор ----------

    private TransferProcessor processorReturning(AccountCallResult result) {
        AccountServiceClient client = mock(AccountServiceClient.class);
        when(client.transfer(any())).thenReturn(result);
        return new TransferProcessor(repository, client, outboxWriter, txManager,
                Clock.fixed(T0.plusSeconds(10).truncatedTo(ChronoUnit.MICROS), java.time.ZoneOffset.UTC));
    }

    private Transfer created(TransferProcessor processor) {
        return processor.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), new BigDecimal("10.5000"), "USD");
    }

    @Test
    void processorStoresOwnerFromAccountServiceOnCompletion() {
        UUID owner = UUID.randomUUID();
        UUID[] id = new UUID[1];
        AccountServiceClient client = mock(AccountServiceClient.class);
        when(client.transfer(any())).thenAnswer(inv -> new AccountCallResult.Completed(
                new InternalTransferResult(id[0], UUID.randomUUID(), owner, new BigDecimal("0.1100"))));
        TransferProcessor processor = new TransferProcessor(repository, client, outboxWriter, txManager,
                Clock.fixed(T0.plusSeconds(10), java.time.ZoneOffset.UTC));
        id[0] = created(processor).getId();

        processor.process(id[0]);

        assertThat(storedOwner(id[0])).isEqualTo(owner);
        assertThat(repository.findById(id[0]).orElseThrow().getStatus()).isEqualTo(TransferStatus.COMPLETED);
    }

    @Test
    void processorLeavesOwnerNullWhenAccountServiceRejects() {
        TransferProcessor processor = processorReturning(new AccountCallResult.Rejected("INSUFFICIENT_FUNDS"));
        Transfer t = created(processor);

        processor.process(t.getId());

        assertThat(repository.findById(t.getId()).orElseThrow().getStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(storedOwner(t.getId())).isNull();
    }

    @Test
    void processorLeavesOwnerNullWhileTransferIsPending() {
        TransferProcessor processor = processorReturning(new AccountCallResult.Unavailable("down"));
        Transfer t = created(processor);

        processor.process(t.getId());

        assertThat(repository.findById(t.getId()).orElseThrow().getStatus()).isEqualTo(TransferStatus.PENDING);
        assertThat(storedOwner(t.getId())).isNull();
    }

    // ---------- имена сторон ----------

    @Test
    void processorStoresShortenedNamesOnCompletion() {
        UUID[] id = new UUID[1];
        AccountServiceClient client = mock(AccountServiceClient.class);
        when(client.transfer(any())).thenAnswer(inv -> new AccountCallResult.Completed(new InternalTransferResult(
                id[0], UUID.randomUUID(), UUID.randomUUID(), BigDecimal.ZERO, "Борис С.", "Анна П.")));
        TransferProcessor processor = new TransferProcessor(repository, client, outboxWriter, txManager,
                Clock.fixed(T0.plusSeconds(10), java.time.ZoneOffset.UTC));
        id[0] = created(processor).getId();

        processor.process(id[0]);

        Transfer stored = repository.findById(id[0]).orElseThrow();
        assertThat(stored.getFromOwnerName()).isEqualTo("Борис С.");
        assertThat(stored.getToOwnerName()).isEqualTo("Анна П.");
    }

    @Test
    void processorStoresRecipientNameOfRejectedTransfer() {
        TransferProcessor processor =
                processorReturning(new AccountCallResult.Rejected("INSUFFICIENT_FUNDS", "Анна П."));
        Transfer t = created(processor);

        processor.process(t.getId());

        Transfer stored = repository.findById(t.getId()).orElseThrow();
        assertThat(stored.getToOwnerName()).isEqualTo("Анна П.");
        assertThat(stored.getFromOwnerName()).isNull();
    }
}
