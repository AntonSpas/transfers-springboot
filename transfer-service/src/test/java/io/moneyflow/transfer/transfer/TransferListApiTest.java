package io.moneyflow.transfer.transfer;

import com.fasterxml.jackson.databind.JsonNode;
import io.moneyflow.transfer.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@code GET /transfers}: исходящие, входящие и все переводы, приватность, фильтры, порядок, страницы и чужие данные. */
class TransferListApiTest extends IntegrationTestBase {

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired
    private TransferRepository repository;
    @Autowired
    private JdbcTemplate jdbc;

    private final UUID me = UUID.randomUUID();
    private final UUID stranger = UUID.randomUUID();

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM transfers");
    }

    private Transfer pending(UUID initiator, Instant createdAt) {
        return Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(), initiator, UUID.randomUUID(),
                UUID.randomUUID(), new BigDecimal("10.5"), "USD", createdAt);
    }

    private Transfer saved(UUID initiator, Instant createdAt, TransferStatus target) {
        Transfer t = pending(initiator, createdAt);
        Instant done = createdAt.plusSeconds(1);
        switch (target) {
            case COMPLETED -> t.complete(done, BigDecimal.ZERO, UUID.randomUUID());
            case FAILED -> t.fail("INSUFFICIENT_FUNDS", done);
            case REVERSED -> {
                t.complete(done, BigDecimal.ZERO, UUID.randomUUID());
                t.reverse(done.plusSeconds(1));
            }
            case PENDING -> {
            }
        }
        return repository.saveAndFlush(t);
    }

    private ResultActions list(UUID user, String query) throws Exception {
        var request = get("/transfers" + query);
        if (user != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer(user));
        }
        return mockMvc.perform(request);
    }

    private JsonNode json(UUID user, String query) throws Exception {
        MvcResult result = list(user, query).andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private static List<String> ids(JsonNode page) {
        List<String> ids = new ArrayList<>();
        page.get("content").forEach(n -> ids.add(n.get("id").asText()));
        return ids;
    }

    // ---------- доступ ----------

    @Test
    void requestWithoutTokenIsUnauthorized() throws Exception {
        list(null, "").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void expiredTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/transfers").header(HttpHeaders.AUTHORIZATION, expiredBearer(me)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void userSeesOnlyOwnOutgoingTransfers() throws Exception {
        Transfer mine = saved(me, T0, TransferStatus.COMPLETED);
        saved(stranger, T0.plusSeconds(5), TransferStatus.COMPLETED);

        assertThat(ids(json(me, "?direction=outgoing"))).containsExactly(mine.getId().toString());
        assertThat(json(stranger, "?direction=outgoing").get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void userWhoIsOnlyTheRecipientSeesNoOutgoing() throws Exception {
        UUID recipient = UUID.randomUUID();
        Transfer t = pending(me, T0);
        t.complete(T0.plusSeconds(1), BigDecimal.ZERO, recipient);
        repository.saveAndFlush(t);

        assertThat(json(recipient, "?direction=outgoing").get("totalElements").asLong()).isZero();
    }

    @Test
    void userWithoutTransfersGetsEmptyPage() throws Exception {
        list(UUID.randomUUID(), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
    }

    // ---------- состав элемента ----------

    @Test
    void itemMatchesGetByIdPlusDirectionAndHidesInternals() throws Exception {
        Transfer t = saved(me, T0, TransferStatus.COMPLETED);

        JsonNode item = json(me, "").get("content").get(0);
        JsonNode single = objectMapper.readTree(mockMvc.perform(get("/transfers/{id}", t.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(me)))
                .andReturn().getResponse().getContentAsString());

        assertThat(item.get("direction").asText()).isEqualTo("OUTGOING");
        List<String> itemFields = new ArrayList<>();
        item.fieldNames().forEachRemaining(itemFields::add);
        List<String> singleFields = new ArrayList<>();
        single.fieldNames().forEachRemaining(singleFields::add);
        singleFields.add("direction");
        assertThat(itemFields).containsExactlyInAnyOrderElementsOf(singleFields);
    }

    @Test
    void itemValuesEqualGetByIdValues() throws Exception {
        Transfer t = saved(me, T0, TransferStatus.FAILED);

        JsonNode item = json(me, "").get("content").get(0);
        JsonNode single = objectMapper.readTree(mockMvc.perform(get("/transfers/{id}", t.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(me)))
                .andReturn().getResponse().getContentAsString());

        Iterator<String> names = single.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            assertThat(item.get(name)).as(name).isEqualTo(single.get(name));
        }
        assertThat(item.get("failureReason").asText()).isEqualTo("INSUFFICIENT_FUNDS");
    }

    @Test
    void responseHasNoOwnerKeyOrInitiatorFields() throws Exception {
        saved(me, T0, TransferStatus.COMPLETED);

        String body = list(me, "").andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("idempotencyKey", "initiatorId", "toOwnerId", "retryAttempts");
    }

    // ---------- порядок и страницы ----------

    @Test
    void newestFirstWithIdAsTieBreaker() throws Exception {
        Transfer old = saved(me, T0, TransferStatus.COMPLETED);
        Transfer fresh = saved(me, T0.plusSeconds(60), TransferStatus.FAILED);

        assertThat(ids(json(me, ""))).containsExactly(fresh.getId().toString(), old.getId().toString());
    }

    @Test
    void equalCreationTimeIsOrderedByIdDescending() throws Exception {
        List<Transfer> same = List.of(saved(me, T0, TransferStatus.COMPLETED), saved(me, T0, TransferStatus.COMPLETED),
                saved(me, T0, TransferStatus.COMPLETED));
        List<String> expected = same.stream().map(t -> t.getId().toString()).sorted(java.util.Comparator.reverseOrder()).toList();

        assertThat(ids(json(me, ""))).containsExactlyElementsOf(expected);
    }

    @Test
    void pagingWorksAcrossPages() throws Exception {
        for (int i = 0; i < 5; i++) {
            saved(me, T0.plusSeconds(i), TransferStatus.COMPLETED);
        }

        JsonNode first = json(me, "?page=0&size=2");
        JsonNode last = json(me, "?page=2&size=2");

        assertThat(first.get("totalElements").asLong()).isEqualTo(5);
        assertThat(first.get("totalPages").asInt()).isEqualTo(3);
        assertThat(first.get("content")).hasSize(2);
        assertThat(last.get("content")).hasSize(1);
        assertThat(last.get("content").get(0).get("createdAt").asText()).startsWith("2026-12-01T10:00:00");
        assertThat(json(me, "?page=3&size=2").get("content")).isEmpty();
    }

    @Test
    void sizeIsClampedAndNegativePageBecomesFirst() throws Exception {
        saved(me, T0, TransferStatus.COMPLETED);

        assertThat(json(me, "?size=1000").get("size").asInt()).isEqualTo(100);
        assertThat(json(me, "?size=0").get("size").asInt()).isEqualTo(1);
        assertThat(json(me, "?page=-3").get("page").asInt()).isZero();
    }

    @Test
    void clientCannotChooseSortOrder() throws Exception {
        Transfer old = saved(me, T0, TransferStatus.COMPLETED);
        Transfer fresh = saved(me, T0.plusSeconds(9), TransferStatus.COMPLETED);

        assertThat(ids(json(me, "?sort=createdAt,asc&sort=amount,asc")))
                .containsExactly(fresh.getId().toString(), old.getId().toString());
    }

    // ---------- фильтры ----------

    @Test
    void statusFilterReturnsOnlyThatStatus() throws Exception {
        saved(me, T0, TransferStatus.COMPLETED);
        Transfer failed = saved(me, T0.plusSeconds(1), TransferStatus.FAILED);
        saved(me, T0.plusSeconds(2), TransferStatus.PENDING);
        Transfer reversed = saved(me, T0.plusSeconds(3), TransferStatus.REVERSED);

        assertThat(ids(json(me, "?status=FAILED"))).containsExactly(failed.getId().toString());
        assertThat(ids(json(me, "?status=REVERSED"))).containsExactly(reversed.getId().toString());
        assertThat(json(me, "?status=PENDING").get("totalElements").asLong()).isEqualTo(1);
        assertThat(json(me, "").get("totalElements").asLong()).isEqualTo(4);
    }

    @Test
    void periodFilterIncludesFromAndExcludesTo() throws Exception {
        saved(me, T0, TransferStatus.COMPLETED);
        Transfer middle = saved(me, T0.plusSeconds(60), TransferStatus.COMPLETED);
        saved(me, T0.plusSeconds(120), TransferStatus.COMPLETED);

        JsonNode page = json(me, "?from=" + T0.plusSeconds(60) + "&to=" + T0.plusSeconds(120));

        assertThat(ids(page)).containsExactly(middle.getId().toString());
    }

    @Test
    void fromAloneAndToAloneAreSupported() throws Exception {
        saved(me, T0, TransferStatus.COMPLETED);
        saved(me, T0.plusSeconds(60), TransferStatus.COMPLETED);

        assertThat(json(me, "?from=" + T0.plusSeconds(30)).get("totalElements").asLong()).isEqualTo(1);
        assertThat(json(me, "?to=" + T0.plusSeconds(30)).get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void filtersCombineAndNeverLeakOtherUsers() throws Exception {
        Transfer mine = saved(me, T0, TransferStatus.FAILED);
        saved(me, T0, TransferStatus.COMPLETED);
        saved(stranger, T0, TransferStatus.FAILED);

        assertThat(ids(json(me, "?status=FAILED&from=" + T0.minusSeconds(1) + "&to=" + T0.plusSeconds(1))))
                .containsExactly(mine.getId().toString());
    }

    // ---------- direction и неверные параметры ----------

    @Test
    void directionOutgoingIsAcceptedInAnyCase() throws Exception {
        saved(me, T0, TransferStatus.COMPLETED);

        assertThat(json(me, "?direction=outgoing").get("totalElements").asLong()).isEqualTo(1);
        assertThat(json(me, "?direction=OUTGOING").get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void unknownDirectionIsRejected() throws Exception {
        for (String direction : List.of("sideways", "", "in", "both")) {
            list(me, "?direction=" + direction)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_LIST_PARAMETER"));
        }
    }

    @Test
    void fromNotBeforeToIsRejected() throws Exception {
        list(me, "?from=" + T0 + "&to=" + T0).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_LIST_PARAMETER"));
        list(me, "?from=" + T0.plusSeconds(1) + "&to=" + T0).andExpect(status().isBadRequest());
    }

    @Test
    void unparsableValuesAreBadRequestInApiErrorFormat() throws Exception {
        for (String query : List.of("?status=DONE", "?from=yesterday", "?to=2026-13-45", "?page=abc", "?size=x")) {
            list(me, query).andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.code").isNotEmpty());
        }
    }

    // ---------- входящие и все (1.14) ----------

    private Transfer received(UUID sender, UUID recipient, Instant createdAt, String fee) {
        Transfer t = pending(sender, createdAt);
        t.complete(createdAt.plusSeconds(1), new BigDecimal(fee), recipient);
        return repository.saveAndFlush(t);
    }

    private Transfer reversedTo(UUID sender, UUID recipient, Instant createdAt) {
        Transfer t = pending(sender, createdAt);
        t.complete(createdAt.plusSeconds(1), BigDecimal.ZERO, recipient);
        t.reverse(createdAt.plusSeconds(2));
        return repository.saveAndFlush(t);
    }

    @Test
    void incomingShowsCompletedAndReversedTransfersCreditedToTheUser() throws Exception {
        Transfer done = received(stranger, me, T0, "0.5000");
        Transfer reversed = reversedTo(stranger, me, T0.plusSeconds(10));
        received(stranger, UUID.randomUUID(), T0.plusSeconds(20), "0");

        JsonNode page = json(me, "?direction=incoming");

        assertThat(ids(page)).containsExactly(reversed.getId().toString(), done.getId().toString());
        assertThat(page.get("content").get(0).get("status").asText()).isEqualTo("REVERSED");
        assertThat(page.get("content").get(0).get("reversedAt").asText()).isNotBlank();
        assertThat(page.get("content").get(1).get("direction").asText()).isEqualTo("INCOMING");
    }

    @Test
    void recipientDoesNotSeeFailedOrPendingTransfers() throws Exception {
        saved(stranger, T0, TransferStatus.FAILED);
        saved(stranger, T0.plusSeconds(1), TransferStatus.PENDING);

        assertThat(json(me, "?direction=incoming").get("totalElements").asLong()).isZero();
        assertThat(json(me, "").get("totalElements").asLong()).isZero();
        assertThat(json(me, "?direction=incoming&status=FAILED").get("totalElements").asLong()).isZero();
    }

    @Test
    void incomingItemHidesFeeFailureReasonOwnerAndKey() throws Exception {
        Transfer t = received(stranger, me, T0, "0.7000");

        MvcResult result = list(me, "?direction=incoming").andExpect(status().isOk()).andReturn();
        String body = result.getResponse().getContentAsString();
        JsonNode item = objectMapper.readTree(body).get("content").get(0);

        assertThat(item.get("fromAccountId").asText()).isEqualTo(t.getFromAccountId().toString());
        assertThat(item.get("toAccountId").asText()).isEqualTo(t.getToAccountId().toString());
        assertThat(item.get("amount").decimalValue()).isEqualByComparingTo("10.5");
        assertThat(item.get("fee").isNull()).isTrue();
        assertThat(item.get("failureReason").isNull()).isTrue();
        assertThat(body).doesNotContain(stranger.toString(), me.toString(), "idempotencyKey", "initiatorId",
                "toOwnerId", "key-", "0.7");
    }

    @Test
    void outgoingItemStillShowsTheFee() throws Exception {
        received(me, UUID.randomUUID(), T0, "0.5000");

        JsonNode item = json(me, "?direction=outgoing").get("content").get(0);

        assertThat(item.get("fee").decimalValue()).isEqualByComparingTo("0.5");
        assertThat(item.get("direction").asText()).isEqualTo("OUTGOING");
    }

    @Test
    void allIsTheDefaultAndMergesOutgoingAndIncomingNewestFirst() throws Exception {
        Transfer sent = saved(me, T0, TransferStatus.FAILED);
        Transfer got = received(stranger, me, T0.plusSeconds(30), "0");
        saved(stranger, T0.plusSeconds(60), TransferStatus.COMPLETED);

        JsonNode byDefault = json(me, "");
        JsonNode explicit = json(me, "?direction=all");

        assertThat(ids(byDefault)).containsExactly(got.getId().toString(), sent.getId().toString());
        assertThat(ids(explicit)).isEqualTo(ids(byDefault));
        assertThat(byDefault.get("content").get(0).get("direction").asText()).isEqualTo("INCOMING");
        assertThat(byDefault.get("content").get(1).get("direction").asText()).isEqualTo("OUTGOING");
        assertThat(byDefault.get("totalElements").asLong()).isEqualTo(2);
    }

    @Test
    void transferBetweenOwnAccountsAppearsOnceInAllAsOutgoing() throws Exception {
        Transfer own = received(me, me, T0, "0.5000");

        JsonNode all = json(me, "?direction=all");

        assertThat(ids(all)).containsExactly(own.getId().toString());
        assertThat(all.get("totalElements").asLong()).isEqualTo(1);
        assertThat(all.get("content").get(0).get("direction").asText()).isEqualTo("OUTGOING");
        assertThat(all.get("content").get(0).get("fee").decimalValue()).isEqualByComparingTo("0.5");
    }

    @Test
    void transferBetweenOwnAccountsIsAlsoInIncomingAndOutgoingViewsOnce() throws Exception {
        Transfer own = received(me, me, T0, "0.5000");

        assertThat(ids(json(me, "?direction=outgoing"))).containsExactly(own.getId().toString());
        JsonNode incoming = json(me, "?direction=incoming");
        assertThat(ids(incoming)).containsExactly(own.getId().toString());
        assertThat(incoming.get("content").get(0).get("direction").asText()).isEqualTo("INCOMING");
        assertThat(incoming.get("content").get(0).get("fee").isNull()).isTrue();
    }

    @Test
    void completedTransferWithoutOwnerIsNotIncomingAndDoesNotBreakTheList() throws Exception {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into transfers (id, idempotency_key, initiator_id, from_account_id, to_account_id, "
                        + "amount, currency, status) values (?, ?, ?, ?, ?, 10.5, 'USD', 'COMPLETED')",
                id, "key-" + id, stranger, UUID.randomUUID(), UUID.randomUUID());
        Transfer mine = saved(me, T0, TransferStatus.COMPLETED);

        assertThat(json(me, "?direction=incoming").get("totalElements").asLong()).isZero();
        assertThat(ids(json(me, ""))).containsExactly(mine.getId().toString());
        assertThat(json(stranger, "").get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void incomingFiltersPagingAndStrangersWork() throws Exception {
        Transfer a = received(stranger, me, T0, "0");
        Transfer b = reversedTo(stranger, me, T0.plusSeconds(60));
        received(stranger, UUID.randomUUID(), T0.plusSeconds(30), "0");

        assertThat(ids(json(me, "?direction=incoming&status=REVERSED"))).containsExactly(b.getId().toString());
        assertThat(ids(json(me, "?direction=incoming&from=" + T0.plusSeconds(10) + "&to=" + T0.plusSeconds(120))))
                .containsExactly(b.getId().toString());
        JsonNode second = json(me, "?direction=incoming&page=1&size=1");
        assertThat(ids(second)).containsExactly(a.getId().toString());
        assertThat(second.get("totalPages").asInt()).isEqualTo(2);
        assertThat(json(UUID.randomUUID(), "?direction=incoming").get("totalElements").asLong()).isZero();
    }

    @Test
    void directionIsCaseInsensitive() throws Exception {
        received(stranger, me, T0, "0");

        assertThat(json(me, "?direction=INCOMING").get("totalElements").asLong()).isEqualTo(1);
        assertThat(json(me, "?direction=All").get("totalElements").asLong()).isEqualTo(1);
    }
}
