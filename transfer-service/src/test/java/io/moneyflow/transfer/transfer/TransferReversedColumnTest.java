package io.moneyflow.transfer.transfer;

import io.moneyflow.transfer.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Миграция V5: статус {@code REVERSED} и колонка {@code reversed_at} с ограничениями, сохранение через JPA. */
class TransferReversedColumnTest extends IntegrationTestBase {

    @Autowired
    private TransferRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID insert(String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into transfers (id, idempotency_key, initiator_id, from_account_id, to_account_id, "
                        + "amount, currency, status) values (?, ?, ?, ?, ?, 10.5, 'USD', ?)",
                id, "key-" + id, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), status);
        return id;
    }

    @Test
    void reversedStatusRequiresReversedAt_andOnlyReversedMayHaveIt() {
        UUID completed = insert("COMPLETED");
        UUID pending = insert("PENDING");

        assertThatThrownBy(() -> insert("REVERSED")).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_transfers_reversed");
        assertThatThrownBy(() -> jdbc.update("update transfers set reversed_at = now() where id = ?", completed))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_transfers_reversed");
        assertThatThrownBy(() -> jdbc.update("update transfers set status = 'REVERSED' where id = ?", pending))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_transfers_reversed");

        jdbc.update("update transfers set status = 'REVERSED', reversed_at = now() where id = ?", completed);
        assertThat(jdbc.queryForObject("select status from transfers where id = ?", String.class, completed))
                .isEqualTo("REVERSED");
    }

    @Test
    void unknownStatusIsStillRejected() {
        assertThatThrownBy(() -> insert("CANCELLED")).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_transfers_status");
    }

    @Test
    void reversalIsPersistedThroughJpa() {
        Instant created = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Transfer transfer = Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("123.45"), "USD", created);
        transfer.complete(created, new BigDecimal("1.23"));
        repository.saveAndFlush(transfer);
        assertThat(repository.findById(transfer.getId()).orElseThrow().getReversedAt()).isNull();

        Instant reversed = created.plusSeconds(60);
        transfer.reverse(reversed);
        repository.saveAndFlush(transfer);

        Transfer reloaded = repository.findById(transfer.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(TransferStatus.REVERSED);
        assertThat(reloaded.getReversedAt()).isEqualTo(reversed);
        assertThat(reloaded.getFee()).isEqualByComparingTo("1.23");
    }
}
