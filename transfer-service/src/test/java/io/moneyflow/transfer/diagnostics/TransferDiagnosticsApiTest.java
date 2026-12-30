package io.moneyflow.transfer.diagnostics;

import com.fasterxml.jackson.databind.JsonNode;
import io.moneyflow.events.EventTypes;
import io.moneyflow.transfer.config.DiagnosticsProperties;
import io.moneyflow.transfer.config.DiagnosticsTokenFilter;
import io.moneyflow.transfer.outbox.OutboxEvent;
import io.moneyflow.transfer.outbox.OutboxRepository;
import io.moneyflow.transfer.support.IntegrationTestBase;
import io.moneyflow.transfer.transfer.Transfer;
import io.moneyflow.transfer.transfer.TransferRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Состав ответа {@code GET /internal/diagnostics/transfers/{id}}. */
class TransferDiagnosticsApiTest extends IntegrationTestBase {

    @Autowired
    private DiagnosticsProperties diagnostics;

    @Autowired
    private TransferRepository transfers;

    @Autowired
    private OutboxRepository outbox;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Test
    void reversedTransferHasFeeReversalTimeAndBothEvents() throws Exception {
        Transfer transfer = pending();
        transfer.complete(now.plusSeconds(1), new BigDecimal("0.11"));
        transfer.reverse(now.plusSeconds(2));
        transfers.saveAndFlush(transfer);

        OutboxEvent completed = event(transfer, EventTypes.TRANSFER_COMPLETED, now.plusSeconds(1));
        completed.markPublished(now.plusSeconds(3));
        OutboxEvent reversed = event(transfer, EventTypes.TRANSFER_REVERSED, now.plusSeconds(2));
        reversed.recordPublishFailure("RecordTooLargeException: too big", 1, now.plusSeconds(4));
        // сохраняются в обратном порядке: порядок в ответе задаёт время создания
        outbox.saveAndFlush(reversed);
        outbox.saveAndFlush(completed);

        JsonNode body = diagnose(transfer.getId());

        assertThat(body.path("status").asText()).isEqualTo("REVERSED");
        assertThat(body.path("amount").decimalValue()).isEqualByComparingTo("10.5");
        assertThat(body.path("fee").decimalValue()).isEqualByComparingTo("0.11");
        assertThat(body.path("currency").asText()).isEqualTo("USD");
        assertThat(body.path("fromAccountId").asText()).isEqualTo(transfer.getFromAccountId().toString());
        assertThat(body.path("toAccountId").asText()).isEqualTo(transfer.getToAccountId().toString());
        assertThat(instant(body, "reversedAt")).isEqualTo(now.plusSeconds(2));

        JsonNode events = body.path("events");
        assertThat(events.size()).isEqualTo(2);
        assertThat(events.path(0).path("id").asText()).isEqualTo(completed.getId().toString());
        assertThat(events.path(0).path("type").asText()).isEqualTo(EventTypes.TRANSFER_COMPLETED);
        assertThat(instant(events.path(0), "publishedAt")).isEqualTo(now.plusSeconds(3));
        assertThat(events.path(0).path("parkedAt").isNull()).isTrue();
        assertThat(events.path(1).path("id").asText()).isEqualTo(reversed.getId().toString());
        assertThat(events.path(1).path("type").asText()).isEqualTo(EventTypes.TRANSFER_REVERSED);
        assertThat(events.path(1).path("publishedAt").isNull()).isTrue();
        assertThat(events.path(1).path("attempts").asInt()).isEqualTo(1);
        assertThat(instant(events.path(1), "parkedAt")).isEqualTo(now.plusSeconds(4));
        assertThat(events.path(1).path("lastError").asText()).isEqualTo("RecordTooLargeException: too big");
    }

    /** Точный набор полей: ключ идемпотентности, id пользователей и payload не должны появиться и позже. */
    @Test
    void responseContainsOnlyAllowedFields() throws Exception {
        Transfer transfer = pending();
        transfers.saveAndFlush(transfer);
        outbox.saveAndFlush(event(transfer, EventTypes.TRANSFER_COMPLETED, now));

        JsonNode body = diagnose(transfer.getId());

        assertThat(names(body)).containsExactlyInAnyOrder("id", "status", "failureReason", "amount", "fee",
                "currency", "fromAccountId", "toAccountId", "createdAt", "updatedAt", "reversedAt",
                "retryAttempts", "lastAttemptAt", "retryExhaustedAt", "events");
        assertThat(names(body.path("events").path(0))).containsExactlyInAnyOrder(
                "id", "type", "createdAt", "publishedAt", "attempts", "parkedAt", "lastError");
        assertThat(body.toString()).doesNotContain(transfer.getIdempotencyKey(),
                transfer.getInitiatorId().toString(), "payload-marker");
    }

    @Test
    void pendingTransferShowsRetryStateAndNoEvents() throws Exception {
        Transfer transfer = pending();
        transfer.recordRetryAttempt(now.plusSeconds(1));
        transfer.markRetryExhausted(now.plusSeconds(2));
        transfers.saveAndFlush(transfer);

        JsonNode body = diagnose(transfer.getId());

        assertThat(body.path("status").asText()).isEqualTo("PENDING");
        assertThat(body.path("retryAttempts").asInt()).isEqualTo(1);
        assertThat(instant(body, "lastAttemptAt")).isEqualTo(now.plusSeconds(1));
        assertThat(instant(body, "retryExhaustedAt")).isEqualTo(now.plusSeconds(2));
        assertThat(body.path("events").isArray()).isTrue();
        assertThat(body.path("events").size()).isZero();
    }

    @Test
    void failedTransferShowsReason() throws Exception {
        Transfer transfer = pending();
        transfer.fail("INSUFFICIENT_FUNDS", now.plusSeconds(1));
        transfers.saveAndFlush(transfer);

        JsonNode body = diagnose(transfer.getId());

        assertThat(body.path("status").asText()).isEqualTo("FAILED");
        assertThat(body.path("failureReason").asText()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(body.path("fee").decimalValue()).isEqualByComparingTo("0");
    }

    @Test
    void unknownTransferIsNotFound() throws Exception {
        mockMvc.perform(get("/internal/diagnostics/transfers/{id}", UUID.randomUUID())
                        .header(DiagnosticsTokenFilter.HEADER, diagnostics.apiToken()))
                .andExpect(status().isNotFound());
    }

    private Transfer pending() {
        return Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10.5"), "USD", now);
    }

    private OutboxEvent event(Transfer transfer, String type, Instant createdAt) {
        return OutboxEvent.create(UUID.randomUUID(), transfer.getId(), type,
                "{\"marker\":\"payload-marker\"}", createdAt);
    }

    private JsonNode diagnose(UUID id) throws Exception {
        byte[] body = mockMvc.perform(get("/internal/diagnostics/transfers/{id}", id)
                        .header(DiagnosticsTokenFilter.HEADER, diagnostics.apiToken()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        return objectMapper.readTree(body);
    }

    private static Instant instant(JsonNode node, String field) {
        return Instant.parse(node.path(field).asText());
    }

    private static List<String> names(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    void namesAreNotPartOfTheResponseType() {
        assertThat(TransferDiagnosticsResponse.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName)
                .noneMatch(name -> name.toLowerCase(java.util.Locale.ROOT).contains("name"));
    }
}
