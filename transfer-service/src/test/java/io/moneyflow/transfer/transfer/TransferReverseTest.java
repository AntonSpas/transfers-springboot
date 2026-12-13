package io.moneyflow.transfer.transfer;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Переход {@code COMPLETED → REVERSED} в самой сущности: только из COMPLETED, один раз, финально. */
class TransferReverseTest {

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-01T11:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-01T12:00:00Z");

    private static Transfer pending() {
        return Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10.5"), "USD", T0);
    }

    private static Transfer completed() {
        Transfer transfer = pending();
        transfer.complete(T0, new BigDecimal("0.11"));
        return transfer;
    }

    @Test
    void completedBecomesReversed_withTimeAndUpdatedAt() {
        Transfer transfer = completed();

        assertThat(transfer.reverse(T1)).isTrue();

        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.REVERSED);
        assertThat(transfer.getReversedAt()).isEqualTo(T1);
        assertThat(transfer.getUpdatedAt()).isEqualTo(T1);
        assertThat(transfer.getFee()).isEqualByComparingTo("0.11");
    }

    @Test
    void secondReversal_changesNothing() {
        Transfer transfer = completed();
        transfer.reverse(T1);

        assertThat(transfer.reverse(T2)).isFalse();

        assertThat(transfer.getReversedAt()).isEqualTo(T1);
        assertThat(transfer.getUpdatedAt()).isEqualTo(T1);
    }

    @Test
    void pendingAndFailedCannotBeReversed() {
        Transfer pending = pending();
        Transfer failed = pending();
        failed.fail("INSUFFICIENT_FUNDS", T0);

        assertThat(pending.reverse(T1)).isFalse();
        assertThat(failed.reverse(T1)).isFalse();

        assertThat(pending.getStatus()).isEqualTo(TransferStatus.PENDING);
        assertThat(failed.getStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(pending.getReversedAt()).isNull();
        assertThat(failed.getReversedAt()).isNull();
    }

    @Test
    void reversedIsFinal() {
        Transfer transfer = completed();
        transfer.reverse(T1);

        assertThat(transfer.complete(T2, new BigDecimal("5"))).isFalse();
        assertThat(transfer.fail("X", T2)).isFalse();
        assertThat(transfer.recordRetryAttempt(T2)).isFalse();

        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.REVERSED);
        assertThat(transfer.getFee()).isEqualByComparingTo("0.11");
        assertThat(transfer.getFailureReason()).isNull();
    }
}
