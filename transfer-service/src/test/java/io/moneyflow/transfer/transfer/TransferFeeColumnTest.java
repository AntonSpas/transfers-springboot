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

/** Колонка {@code transfers.fee} (миграция V4): значение по умолчанию, ограничение и сохранение через JPA. */
class TransferFeeColumnTest extends IntegrationTestBase {

    @Autowired
    private TransferRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID insertWithoutFee() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into transfers (id, idempotency_key, initiator_id, from_account_id, to_account_id, "
                        + "amount, currency) values (?, ?, ?, ?, ?, 10.5, 'USD')",
                id, "key-" + id, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        return id;
    }

    @Test
    void rowWrittenWithoutFee_getsZero_asTransfersBeforeFees() {
        UUID id = insertWithoutFee();

        assertThat(jdbc.queryForObject("select fee from transfers where id = ?", BigDecimal.class, id))
                .isEqualByComparingTo("0");
        assertThat(repository.findById(id).orElseThrow().getFee()).isEqualByComparingTo("0");
    }

    @Test
    void negativeFeeIsRejectedByTheDatabase() {
        UUID id = insertWithoutFee();

        assertThatThrownBy(() -> jdbc.update("update transfers set fee = -0.01 where id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_transfers_fee");
    }

    @Test
    void feeSetOnCompletionIsPersisted() {
        Transfer pending = repository.saveAndFlush(Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("123.45"), "USD",
                Instant.now().truncatedTo(ChronoUnit.MICROS)));
        assertThat(repository.findById(pending.getId()).orElseThrow().getFee()).isEqualByComparingTo("0");

        pending.complete(Instant.now().truncatedTo(ChronoUnit.MICROS), new BigDecimal("1.23"));
        repository.saveAndFlush(pending);

        Transfer reloaded = repository.findById(pending.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(reloaded.getFee()).isEqualByComparingTo("1.23");
        assertThat(reloaded.getAmount()).isEqualByComparingTo("123.45");
        assertThat(jdbc.queryForObject("select fee from transfers where id = ?", BigDecimal.class, pending.getId()))
                .isEqualByComparingTo("1.23");
    }
}
