package io.moneyflow.transfer.transfer;

import io.moneyflow.events.EventTypes;
import io.moneyflow.events.TransferReversedEvent;
import io.moneyflow.transfer.outbox.OutboxEvent;
import io.moneyflow.transfer.outbox.OutboxRepository;
import io.moneyflow.transfer.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Сбой между возвратом денег в account-service и фиксацией {@code markReversed} (решение 103).
 *
 * <p>Сбой настоящий: триггер PostgreSQL отклоняет вставку события {@code TransferReversed} для одного перевода.
 * К этому моменту account-service уже ответил, а переход {@code COMPLETED → REVERSED} сделан в той же транзакции,
 * поэтому тест заодно проверяет, что статус откатывается вместе с событием. Шпионы на бины не нужны,
 * и отдельный Spring-контекст не создаётся.
 */
class TransferReversalRecoveryTest extends IntegrationTestBase {

    private static final String TRIGGER = "test_fail_transfer_reversed";

    @Autowired
    private TransferRepository repository;

    @Autowired
    private OutboxRepository outbox;

    @Autowired
    private JdbcTemplate jdbc;

    private final UUID owner = UUID.randomUUID();

    /** Журналы возврата подменённого account-service: по одному на перевод, значение это владелец счёта получателя. */
    private final Map<UUID, UUID> reversalJournals = new ConcurrentHashMap<>();

    @AfterEach
    void dropFailure() {
        jdbc.execute("DROP TRIGGER IF EXISTS " + TRIGGER + " ON outbox_events");
        jdbc.execute("DROP FUNCTION IF EXISTS " + TRIGGER + "()");
    }

    @Test
    void failureAfterMoneyIsReturned_isCompletedByRepeat_withOneEventAndOneReversal() throws Exception {
        Transfer transfer = savedCompleted();
        UUID id = transfer.getId();
        // оба ожидания сразу: после первого запроса MockRestServiceServer новых не принимает
        accountMock.expectReversal(times(2), id).andRespond(idempotentAccountService(id));
        failReversedEventFor(id);

        reverse(id).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

        // 1. деньги уже возвращены: журнал возврата в account-service есть
        assertThat(accountMock.reversalRequests()).hasSize(1);
        assertThat(reversalJournals).containsOnlyKeys(id);
        UUID toOwnerId = reversalJournals.get(id);

        // 2. а перевод остался COMPLETED: переход откатился вместе с событием
        Transfer afterFailure = repository.findById(id).orElseThrow();
        assertThat(afterFailure.getStatus()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(afterFailure.getReversedAt()).isNull();
        assertThat(reversedEvents(id)).isEmpty();

        dropFailure();

        // 3. повтор доводит перевод до REVERSED
        reverse(id).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REVERSED"))
                .andExpect(jsonPath("$.reversedAt").isNotEmpty());

        Transfer recovered = repository.findById(id).orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(TransferStatus.REVERSED);
        assertThat(recovered.getReversedAt()).isNotNull();

        // 4. событие ровно одно, получатель взят из сохранённого ответа account-service
        List<OutboxEvent> events = reversedEvents(id);
        assertThat(events).hasSize(1);
        TransferReversedEvent event = objectMapper.readValue(events.get(0).getPayload(), TransferReversedEvent.class);
        assertThat(event.transferId()).isEqualTo(id);
        assertThat(event.toOwnerId()).isEqualTo(toOwnerId);

        // 5. деньги возвращены один раз: второй вызов был, но получил прежний журнал
        assertThat(accountMock.reversalRequests()).hasSize(2);
        assertThat(reversalJournals).containsExactly(Map.entry(id, toOwnerId));

        // дальше перевод обычный возвращённый: ни вызова account-service, ни нового события
        reverse(id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REVERSED"));
        assertThat(accountMock.reversalRequests()).hasSize(2);
        assertThat(reversedEvents(id)).hasSize(1);
        accountMock.verify();
    }

    private Transfer savedCompleted() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Transfer transfer = Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), owner,
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10.5"), "USD", now);
        transfer.complete(now, BigDecimal.ZERO);
        return repository.saveAndFlush(transfer);
    }

    private ResultActions reverse(UUID id) throws Exception {
        return mockMvc.perform(post("/transfers/{id}/reversal", id).header(HttpHeaders.AUTHORIZATION, bearer(owner)));
    }

    private List<OutboxEvent> reversedEvents(UUID id) {
        return outbox.findAll().stream()
                .filter(e -> e.getAggregateId().equals(id) && e.getType().equals(EventTypes.TRANSFER_REVERSED))
                .toList();
    }

    /** Условие по id перевода: база общая для всех тестов контекста, чужие вставки триггер не трогает. */
    private void failReversedEventFor(UUID transferId) {
        jdbc.execute("""
                CREATE FUNCTION %s() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'injected failure while saving TransferReversed';
                END
                $$""".formatted(TRIGGER));
        jdbc.execute("""
                CREATE TRIGGER %s BEFORE INSERT ON outbox_events FOR EACH ROW
                WHEN (NEW.aggregate_id = '%s'::uuid AND NEW.type = '%s')
                EXECUTE FUNCTION %s()""".formatted(TRIGGER, transferId, EventTypes.TRANSFER_REVERSED, TRIGGER));
    }

    /**
     * Ответы как у account-service: первый вызов двигает деньги и создаёт журнал (201), повтор по тому же
     * {@code transferId} ничего не двигает и отдаёт сохранённый результат (200).
     */
    private ResponseCreator idempotentAccountService(UUID transferId) {
        return request -> {
            UUID fresh = UUID.randomUUID();
            UUID stored = reversalJournals.putIfAbsent(transferId, fresh);
            HttpStatus httpStatus = stored == null ? HttpStatus.CREATED : HttpStatus.OK;
            UUID toOwnerId = stored == null ? fresh : stored;
            String json = """
                    {"transferId":"%s","fromOwnerId":"%s","toOwnerId":"%s","amount":10.5000,"fee":0.0000,"currency":"USD",\
                    "debit":{"type":"REVERSAL_DEBIT"},"credit":{"type":"REVERSAL_CREDIT"}}"""
                    .formatted(transferId, owner, toOwnerId);
            return withStatus(httpStatus).contentType(MediaType.APPLICATION_JSON).body(json).createResponse(request);
        };
    }
}
