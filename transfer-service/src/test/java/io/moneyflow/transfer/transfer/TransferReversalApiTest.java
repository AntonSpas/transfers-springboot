package io.moneyflow.transfer.transfer;

import io.moneyflow.events.EventTypes;
import io.moneyflow.events.TransferReversedEvent;
import io.moneyflow.transfer.outbox.OutboxEvent;
import io.moneyflow.transfer.outbox.OutboxRepository;
import io.moneyflow.transfer.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@code POST /transfers/{id}/reversal}: владелец, статусы, коды ответов, повтор и одновременные запросы. */
class TransferReversalApiTest extends IntegrationTestBase {

    @Autowired
    private TransferRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OutboxRepository outbox;

    private final UUID owner = UUID.randomUUID();
    private final UUID stranger = UUID.randomUUID();

    private Transfer saved(TransferStatus target) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Transfer transfer = Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), owner,
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10.5"), "USD", now);
        switch (target) {
            case COMPLETED -> transfer.complete(now, new BigDecimal("0.11"));
            case FAILED -> transfer.fail("INSUFFICIENT_FUNDS", now);
            case REVERSED -> {
                transfer.complete(now, new BigDecimal("0.11"));
                transfer.reverse(now);
            }
            case PENDING -> {
            }
        }
        return repository.saveAndFlush(transfer);
    }

    private ResultActions reverse(UUID user, Object id) throws Exception {
        return mockMvc.perform(post("/transfers/{id}/reversal", id).header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private int reverseStatus(UUID id) throws Exception {
        return reverse(owner, id).andReturn().getResponse().getStatus();
    }

    private TransferStatus statusOf(UUID id) {
        return repository.findById(id).orElseThrow().getStatus();
    }

    private int outboxCount(UUID id) {
        Integer n = jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ?", Integer.class, id);
        return n == null ? 0 : n;
    }

    private List<OutboxEvent> reversedEvents(UUID id) {
        return outbox.findAll().stream()
                .filter(e -> e.getAggregateId().equals(id) && e.getType().equals(EventTypes.TRANSFER_REVERSED))
                .toList();
    }

    // ------------------------------------------------------------------ успех и повтор

    @Test
    void completedTransfer_isReversed_with201() throws Exception {
        Transfer transfer = saved(TransferStatus.COMPLETED);
        accountMock.expectReversal(once(), transfer.getId()).andRespond(accountMock.reversed());

        reverse(owner, transfer.getId())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(transfer.getId().toString()))
                .andExpect(jsonPath("$.status").value("REVERSED"))
                .andExpect(jsonPath("$.fee").value(0.11))
                .andExpect(jsonPath("$.reversedAt").isNotEmpty());

        Transfer stored = repository.findById(transfer.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(TransferStatus.REVERSED);
        assertThat(stored.getReversedAt()).isNotNull();
        assertThat(accountMock.reversalRequests()).hasSize(1);
        assertThat(accountMock.reversalRequests().get(0).get("initiatorId").asText()).isEqualTo(owner.toString());
        accountMock.verify();
    }

    @Test
    void repeat_returns200_withoutCallingAccountService() throws Exception {
        Transfer transfer = saved(TransferStatus.COMPLETED);
        accountMock.expectReversal(once(), transfer.getId()).andRespond(accountMock.reversed());
        reverse(owner, transfer.getId()).andExpect(status().isCreated());

        reverse(owner, transfer.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVERSED"));

        assertThat(accountMock.reversalRequests()).hasSize(1);
        accountMock.verify();
    }

    @Test
    void alreadyReversedTransfer_isReturnedWithoutAccountCall() throws Exception {
        Transfer transfer = saved(TransferStatus.REVERSED);
        accountMock.expectReversal(never(), transfer.getId());

        reverse(owner, transfer.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REVERSED"));

        accountMock.verify();
    }

    // ------------------------------------------------------------------ отказы без обращения к account-service

    @Test
    void unknownTransfer_returns404() throws Exception {
        reverse(owner, UUID.randomUUID()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TRANSFER_NOT_FOUND"));
    }

    @Test
    void foreignTransfer_returns403_andNothingChanges() throws Exception {
        Transfer transfer = saved(TransferStatus.COMPLETED);
        accountMock.expectReversal(never(), transfer.getId());

        reverse(stranger, transfer.getId()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(statusOf(transfer.getId())).isEqualTo(TransferStatus.COMPLETED);
        accountMock.verify();
    }

    @Test
    void pendingAndFailedTransfers_return409NotReversible() throws Exception {
        for (TransferStatus target : List.of(TransferStatus.PENDING, TransferStatus.FAILED)) {
            Transfer transfer = saved(target);
            accountMock.expectReversal(never(), transfer.getId());

            reverse(owner, transfer.getId()).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("TRANSFER_NOT_REVERSIBLE"));

            assertThat(statusOf(transfer.getId())).isEqualTo(target);
        }
        accountMock.verify();
    }

    @Test
    void withoutToken_returns401() throws Exception {
        mockMvc.perform(post("/transfers/{id}/reversal", UUID.randomUUID())).andExpect(status().isUnauthorized());
    }

    @Test
    void malformedId_returns400() throws Exception {
        reverse(owner, "not-a-uuid").andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ отказы account-service: статус не меняется

    @Test
    void accountRefusals_return409WithItsCode_andKeepCompleted_withoutRetry() throws Exception {
        for (String code : List.of("REVERSAL_INSUFFICIENT_FUNDS", "REVERSAL_WINDOW_EXPIRED")) {
            accountMock.reset();
            Transfer transfer = saved(TransferStatus.COMPLETED);
            accountMock.expectReversal(once(), transfer.getId()).andRespond(accountMock.error(409, code));

            reverse(owner, transfer.getId()).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(code));

            assertThat(statusOf(transfer.getId())).isEqualTo(TransferStatus.COMPLETED);
            assertThat(repository.findById(transfer.getId()).orElseThrow().getReversedAt()).isNull();
            accountMock.verify();
        }
    }

    @Test
    void accountUnavailable_returns503_keepsCompleted_andRepeatCompletesTheReversal() throws Exception {
        Transfer transfer = saved(TransferStatus.COMPLETED);
        accountMock.expectReversal(times(3), transfer.getId()).andRespond(accountMock.busy());

        reverse(owner, transfer.getId()).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ACCOUNT_SERVICE_UNAVAILABLE"));
        assertThat(statusOf(transfer.getId())).isEqualTo(TransferStatus.COMPLETED);
        accountMock.verify();

        // account-service ожил (в том числе мог успеть вернуть деньги до сбоя ответа): повтор довершает переход
        accountMock.reset();
        accountMock.expectReversal(once(), transfer.getId()).andRespond(accountMock.reversed());
        reverse(owner, transfer.getId()).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("REVERSED"));
        accountMock.verify();
    }

    @Test
    void unexpectedAccountAnswer_returns502_andKeepsCompleted() throws Exception {
        Transfer transfer = saved(TransferStatus.COMPLETED);
        accountMock.expectReversal(once(), transfer.getId()).andRespond(accountMock.error(404, "TRANSFER_NOT_FOUND"));

        reverse(owner, transfer.getId()).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("UPSTREAM_ERROR"));

        assertThat(statusOf(transfer.getId())).isEqualTo(TransferStatus.COMPLETED);
        accountMock.verify();
    }

    // ------------------------------------------------------------------ событие в outbox

    @Test
    void reversal_writesOneEventWithTheContractPayload() throws Exception {
        Transfer transfer = saved(TransferStatus.COMPLETED);
        accountMock.expectReversal(once(), transfer.getId()).andRespond(accountMock.reversed());

        reverse(owner, transfer.getId()).andExpect(status().isCreated());

        List<OutboxEvent> events = reversedEvents(transfer.getId());
        assertThat(events).hasSize(1);
        OutboxEvent stored = events.get(0);
        assertThat(stored.getPublishedAt()).isNull();
        TransferReversedEvent event = objectMapper.readValue(stored.getPayload(), TransferReversedEvent.class);
        Transfer reversed = repository.findById(transfer.getId()).orElseThrow();
        assertThat(event.eventId()).isEqualTo(stored.getId());
        assertThat(event.transferId()).isEqualTo(transfer.getId());
        assertThat(event.initiatorId()).isEqualTo(owner);
        assertThat(event.fromAccountId()).isEqualTo(transfer.getFromAccountId());
        assertThat(event.toAccountId()).isEqualTo(transfer.getToAccountId());
        assertThat(event.amount()).isEqualByComparingTo("10.5");
        assertThat(event.fee()).isEqualByComparingTo("0.11");
        assertThat(event.currency()).isEqualTo("USD");
        assertThat(event.occurredAt()).isEqualTo(reversed.getReversedAt());
        assertThat(event.toOwnerId()).as("владелец счёта получателя из ответа account-service").isNotNull();
    }

    @Test
    void repeatAndRefusalsAndOutage_writeNoEvent() throws Exception {
        Transfer repeated = saved(TransferStatus.REVERSED);
        reverse(owner, repeated.getId()).andExpect(status().isOk());
        assertThat(reversedEvents(repeated.getId())).isEmpty();

        accountMock.reset();
        Transfer refused = saved(TransferStatus.COMPLETED);
        accountMock.expectReversal(once(), refused.getId())
                .andRespond(accountMock.error(409, "REVERSAL_INSUFFICIENT_FUNDS"));
        reverse(owner, refused.getId()).andExpect(status().isConflict());
        assertThat(reversedEvents(refused.getId())).isEmpty();

        // MockRestServiceServer не принимает новых ожиданий после первого запроса: начинаем заново
        accountMock.reset();
        Transfer down = saved(TransferStatus.COMPLETED);
        accountMock.expectReversal(times(3), down.getId()).andRespond(accountMock.busy());
        reverse(owner, down.getId()).andExpect(status().isServiceUnavailable());
        assertThat(reversedEvents(down.getId())).isEmpty();
    }

    @Test
    void eventIsWrittenOnceWhenTheReversalIsCompletedByARepeat() throws Exception {
        Transfer transfer = saved(TransferStatus.COMPLETED);
        accountMock.expectReversal(times(3), transfer.getId()).andRespond(accountMock.busy());
        reverse(owner, transfer.getId()).andExpect(status().isServiceUnavailable());
        accountMock.reset();
        accountMock.expectReversal(once(), transfer.getId()).andRespond(accountMock.reversed());

        reverse(owner, transfer.getId()).andExpect(status().isCreated());
        reverse(owner, transfer.getId()).andExpect(status().isOk());

        assertThat(reversedEvents(transfer.getId())).hasSize(1);
    }

    // ------------------------------------------------------------------ конкурентность

    @Test
    void concurrentRequests_reverseOnce_andOnlyOneAccountCall() throws Exception {
        Transfer transfer = saved(TransferStatus.COMPLETED);
        accountMock.expectReversal(once(), transfer.getId()).andRespond(accountMock.reversed());

        List<Integer> statuses = java.util.stream.IntStream.range(0, 8).parallel()
                .mapToObj(i -> {
                    try {
                        return reverseStatus(transfer.getId());
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }).toList();

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 200).count()).isEqualTo(7);
        assertThat(statusOf(transfer.getId())).isEqualTo(TransferStatus.REVERSED);
        assertThat(accountMock.reversalRequests()).hasSize(1);
        assertThat(reversedEvents(transfer.getId())).as("ровно одно событие на возврат").hasSize(1);
        accountMock.verify();
    }
}
