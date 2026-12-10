package io.moneyflow.account.transfer;

import com.fasterxml.jackson.databind.JsonNode;
import io.moneyflow.account.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * POST /internal/transfers/{transferId}/reversal: коды ответов, повтор, отказы и одновременные запросы.
 * Комиссия в общем контексте выключена (её возврат проверяет {@code TransferReversalServiceTest}).
 */
class InternalReversalTest extends IntegrationTestBase {

    private ResultActions transfer(UUID transferId, UUID from, UUID to, String amount) throws Exception {
        String json = objectMapper.writeValueAsString(Map.of(
                "transferId", transferId.toString(),
                "initiatorId", ownerOf(from).toString(),
                "fromAccountId", from.toString(),
                "toAccountId", to.toString(),
                "amount", new BigDecimal(amount),
                "currency", "RUB"));
        return mockMvc.perform(post("/internal/transfers")
                .header("X-Internal-Token", internalToken)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private int transferStatus(UUID from, UUID to, String amount) throws Exception {
        return transfer(UUID.randomUUID(), from, to, amount).andReturn().getResponse().getStatus();
    }

    private ResultActions reverse(UUID transferId, UUID initiatorId) throws Exception {
        return mockMvc.perform(post("/internal/transfers/{id}/reversal", transferId)
                .header("X-Internal-Token", internalToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("initiatorId", initiatorId.toString()))));
    }

    private int reverseStatus(UUID transferId, UUID initiatorId) throws Exception {
        return reverse(transferId, initiatorId).andReturn().getResponse().getStatus();
    }

    private UUID completedTransfer(UUID from, UUID to, String amount) throws Exception {
        UUID transferId = UUID.randomUUID();
        transfer(transferId, from, to, amount).andExpect(status().isCreated());
        return transferId;
    }

    private BigDecimal ledgerSum(UUID account) {
        return jdbc.queryForObject("select coalesce(sum(case direction when 'CREDIT' then amount else -amount end), 0) "
                + "from ledger_entries where account_id = ?", BigDecimal.class, account);
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private int reversalJournals(UUID transferId) {
        return count("select count(*) from ledger_journals r join ledger_journals o on o.id = r.reverses_journal_id "
                + "where o.transfer_id = ?", transferId);
    }

    // ------------------------------------------------------------------ успех и повтор

    @Test
    void reversal_returnsMoney_andRespondsWithBothPostings() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "20");
        UUID transferId = completedTransfer(from, to, "30.25");

        JsonNode json = body(reverse(transferId, ownerOf(from))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.transferId").value(transferId.toString()))
                .andExpect(jsonPath("$.fromAccountId").value(from.toString()))
                .andExpect(jsonPath("$.toAccountId").value(to.toString()))
                .andExpect(jsonPath("$.fromOwnerId").value(ownerOf(from).toString()))
                .andExpect(jsonPath("$.toOwnerId").value(ownerOf(to).toString()))
                .andExpect(jsonPath("$.currency").value("RUB"))
                .andExpect(jsonPath("$.debit.type").value("REVERSAL_DEBIT"))
                .andExpect(jsonPath("$.credit.type").value("REVERSAL_CREDIT")));

        assertThat(decimal(json.get("amount"))).isEqualByComparingTo("30.25");
        assertThat(decimal(json.get("fee"))).isEqualByComparingTo("0");
        assertThat(balanceOf(from)).isEqualByComparingTo("100");
        assertThat(balanceOf(to)).isEqualByComparingTo("20");
        assertThat(ledgerSum(from)).isEqualByComparingTo("100");
        assertThat(ledgerSum(to)).isEqualByComparingTo("20");
        assertThat(countAudit("REVERSAL", transferId)).isEqualTo(1);
    }

    @Test
    void repeat_returns200WithSameResult() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = completedTransfer(from, to, "40");
        JsonNode first = body(reverse(transferId, ownerOf(from)).andExpect(status().isCreated()));

        JsonNode second = body(reverse(transferId, ownerOf(from)).andExpect(status().isOk()));

        assertThat(second.get("debit").get("id").asText()).isEqualTo(first.get("debit").get("id").asText());
        assertThat(second.get("credit").get("id").asText()).isEqualTo(first.get("credit").get("id").asText());
        assertThat(balanceOf(from)).isEqualByComparingTo("100");
        assertThat(reversalJournals(transferId)).isEqualTo(1);
        assertThat(count("select count(*) from account_transactions where transfer_id = ?", transferId)).isEqualTo(4);
    }

    // ------------------------------------------------------------------ отказы: деньги не двигаются

    @Test
    void recipientHasNotEnough_returns409_andChangesNothing() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID third = newAccount("RUB", "0");
        UUID transferId = completedTransfer(from, to, "40");
        completedTransfer(to, third, "30");

        reverse(transferId, ownerOf(from))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVERSAL_INSUFFICIENT_FUNDS"));

        assertThat(balanceOf(from)).isEqualByComparingTo("60");
        assertThat(balanceOf(to)).isEqualByComparingTo("10");
        assertThat(count("select count(*) from account_transactions where transfer_id = ? and type like 'REVERSAL%'",
                transferId)).isZero();
        assertThat(reversalJournals(transferId)).isZero();
    }

    @Test
    void unknownTransfer_returns404() throws Exception {
        reverse(UUID.randomUUID(), UUID.randomUUID())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TRANSFER_NOT_FOUND"));
    }

    @Test
    void foreignInitiator_returns403_andChangesNothing() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = completedTransfer(from, to, "40");

        reverse(transferId, ownerOf(to)).andExpect(status().isForbidden());
        reverse(transferId, UUID.randomUUID()).andExpect(status().isForbidden());

        assertThat(balanceOf(from)).isEqualByComparingTo("60");
        assertThat(balanceOf(to)).isEqualByComparingTo("40");
        assertThat(reversalJournals(transferId)).isZero();
    }

    @Test
    void missingInitiator_returns400() throws Exception {
        mockMvc.perform(post("/internal/transfers/{id}/reversal", UUID.randomUUID())
                        .header("X-Internal-Token", internalToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.violations[0].field").value("initiatorId"));
    }

    @Test
    void withoutInternalToken_isRejected() throws Exception {
        mockMvc.perform(post("/internal/transfers/{id}/reversal", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"initiatorId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ конкурентность

    @Test
    void concurrentReversalsOfOneTransfer_moveMoneyOnce() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = completedTransfer(from, to, "25");
        UUID initiator = ownerOf(from);

        List<Integer> statuses = runConcurrently(10, i -> () -> reverseStatus(transferId, initiator));

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 200).count()).isEqualTo(9);
        assertThat(balanceOf(from)).isEqualByComparingTo("100");
        assertThat(balanceOf(to)).isEqualByComparingTo("0");
        assertThat(reversalJournals(transferId)).isEqualTo(1);
        assertThat(count("select count(*) from account_transactions where transfer_id = ? and type like 'REVERSAL%'",
                transferId)).isEqualTo(2);
        assertThat(countAudit("REVERSAL", transferId)).isEqualTo(1);
    }

    @Test
    void reversalRacingWithRecipientSpendingTheSameMoney_exactlyOneWins() throws Exception {
        for (int round = 0; round < 5; round++) {
            UUID from = newAccount("RUB", "100");
            UUID to = newAccount("RUB", "0");
            UUID third = newAccount("RUB", "0");
            UUID transferId = completedTransfer(from, to, "100");
            UUID initiator = ownerOf(from);

            // получатель тратит всё полученное одновременно с возвратом: деньги нельзя вернуть и потратить
            List<Integer> statuses = runConcurrently(2, i -> i == 0
                    ? () -> reverseStatus(transferId, initiator)
                    : () -> transferStatus(to, third, "100"));

            int reversal = statuses.get(0);
            int spend = statuses.get(1);
            assertThat(List.of(reversal, spend))
                    .as("раунд %d", round)
                    .isIn(List.of(201, 422), List.of(409, 201));
            assertThat(balanceOf(to)).isEqualByComparingTo("0");
            assertThat(balanceOf(from).add(balanceOf(third))).isEqualByComparingTo("100");
            assertThat(ledgerSum(from)).isEqualByComparingTo(balanceOf(from));
            assertThat(ledgerSum(to)).isEqualByComparingTo(balanceOf(to));
            assertThat(ledgerSum(third)).isEqualByComparingTo(balanceOf(third));
        }
    }

    @Test
    void reversalAmongParallelTransfersOfBothAccounts_doesNotDeadlock_andKeepsLedgerEqualToBalances() throws Exception {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "50");
        UUID transferId = completedTransfer(from, to, "100");
        UUID initiator = ownerOf(from);
        BigDecimal total = balanceOf(from).add(balanceOf(to));

        // 1 возврат, 10 переводов from→to и 10 переводов to→from (на счёте получателя всегда хватает на возврат)
        List<Integer> statuses = runConcurrently(21, i -> i == 0
                ? () -> reverseStatus(transferId, initiator)
                : i % 2 == 1
                        ? () -> transferStatus(from, to, "1")
                        : () -> transferStatus(to, from, "1"));

        assertThat(statuses.get(0)).isEqualTo(201);
        assertThat(statuses.subList(1, statuses.size())).containsOnly(201);
        assertThat(balanceOf(from).add(balanceOf(to))).isEqualByComparingTo(total);
        assertThat(ledgerSum(from)).isEqualByComparingTo(balanceOf(from));
        assertThat(ledgerSum(to)).isEqualByComparingTo(balanceOf(to));
        assertThat(reversalJournals(transferId)).isEqualTo(1);
    }
}
