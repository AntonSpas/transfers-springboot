package io.moneyflow.transfer.transfer;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Приватность элемента списка и разбор параметра direction без Spring-контекста. */
class TransferListItemTest {

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    private static Transfer completed() {
        Transfer t = Transfer.createPending(UUID.randomUUID(), "secret-key", UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), new BigDecimal("10.5"), "USD", T0);
        t.complete(T0.plusSeconds(1), new BigDecimal("0.11"), UUID.randomUUID());
        return t;
    }

    @Test
    void outgoingItemKeepsFee() {
        TransferListItem item = TransferListItem.from(completed(), TransferDirection.OUTGOING);

        assertThat(item.fee()).isEqualByComparingTo("0.11");
        assertThat(item.direction()).isEqualTo(TransferDirection.OUTGOING);
    }

    @Test
    void incomingItemHidesFeeAndFailureReasonButKeepsSenderAccountAndAmount() {
        Transfer t = completed();

        TransferListItem item = TransferListItem.from(t, TransferDirection.INCOMING);

        assertThat(item.fee()).isNull();
        assertThat(item.failureReason()).isNull();
        assertThat(item.fromAccountId()).isEqualTo(t.getFromAccountId());
        assertThat(item.amount()).isEqualByComparingTo("10.5");
        assertThat(item.direction()).isEqualTo(TransferDirection.INCOMING);
    }

    @Test
    void itemTypeHasNoFieldsForOwnersOrKey() {
        assertThat(TransferListItem.class.getRecordComponents())
                .extracting(c -> c.getName())
                .doesNotContain("initiatorId", "toOwnerId", "idempotencyKey", "retryAttempts");
    }

    @Test
    void directionParsing() {
        assertThat(TransferListDirection.parse(null)).isEqualTo(TransferListDirection.ALL);
        assertThat(TransferListDirection.parse("incoming")).isEqualTo(TransferListDirection.INCOMING);
        assertThat(TransferListDirection.parse("Outgoing")).isEqualTo(TransferListDirection.OUTGOING);
        assertThatThrownBy(() -> TransferListDirection.parse("x")).isInstanceOf(InvalidListParameterException.class);
    }

    @Test
    void bothRolesSeeStoredNames() {
        Transfer t = completed();
        Transfer named = Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), UUID.randomUUID(),
                t.getFromAccountId(), t.getToAccountId(), t.getAmount(), t.getCurrency(), T0);
        named.complete(T0.plusSeconds(1), new BigDecimal("0.11"), UUID.randomUUID(), "Борис С.", "Анна П.");

        for (TransferDirection direction : TransferDirection.values()) {
            TransferListItem item = TransferListItem.from(named, direction);
            assertThat(item.senderName()).isEqualTo("Борис С.");
            assertThat(item.recipientName()).isEqualTo("Анна П.");
        }
        assertThat(TransferListItem.from(named, TransferDirection.INCOMING).toString()).doesNotContain("Анна");
    }

    @Test
    void reversalDeadlineIsForSenderOnly() {
        Instant until = T0.plusSeconds(3600);
        Transfer t = Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("1"), "USD", T0);
        t.complete(T0.plusSeconds(1), BigDecimal.ZERO, UUID.randomUUID(), null, null, until);

        assertThat(TransferListItem.from(t, TransferDirection.OUTGOING).reversibleUntil()).isEqualTo(until);
        assertThat(TransferListItem.from(t, TransferDirection.INCOMING).reversibleUntil()).isNull();
    }
}
