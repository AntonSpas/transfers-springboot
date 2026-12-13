package io.moneyflow.account.diagnostics;

import com.fasterxml.jackson.databind.JsonNode;
import io.moneyflow.account.account.CurrencyRepository;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.cache.BalanceCache;
import io.moneyflow.account.config.DiagnosticsProperties;
import io.moneyflow.account.config.DiagnosticsTokenFilter;
import io.moneyflow.account.fee.FeeProperties;
import io.moneyflow.account.fee.TransferFeeCalculator;
import io.moneyflow.account.ledger.LedgerService;
import io.moneyflow.account.support.IntegrationTestBase;
import io.moneyflow.account.transaction.AccountTransactionRepository;
import io.moneyflow.account.transfer.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Состав ответа {@code GET /internal/diagnostics/transfers/{transferId}/ledger}. Ставка комиссии в общем контексте
 * нулевая, поэтому перевод с комиссией создаётся собранным вручную {@link TransferService}, как в TransferFeeTest.
 */
class LedgerDiagnosticsApiTest extends IntegrationTestBase {

    @Autowired
    private DiagnosticsProperties diagnostics;
    @Autowired
    private AccountTransactionRepository transactions;
    @Autowired
    private AuditService audit;
    @Autowired
    private CurrencyRepository currencies;
    @Autowired
    private LedgerService ledger;
    @Autowired
    private BalanceCache balanceCache;
    @Autowired
    private PlatformTransactionManager txManager;

    @Test
    void transferWithoutFeeHasOneJournalWithTwoEntries() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer("0", from, to, "40");

        JsonNode body = ledgerOf(transferId);

        assertThat(body.path("transferId").asText()).isEqualTo(transferId.toString());
        assertThat(body.path("journals").size()).isEqualTo(1);
        JsonNode journal = body.path("journals").path(0);
        assertThat(journal.path("kind").asText()).isEqualTo("TRANSFER");
        assertThat(journal.path("reversesJournalId").isNull()).isTrue();
        assertThat(entries(journal)).containsExactly(
                "DEBIT " + from + " 40 RUB",
                "CREDIT " + to + " 40 RUB");
    }

    @Test
    void transferWithFeeHasFeesEntry() throws Exception {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer("1", from, to, "100");

        JsonNode journal = ledgerOf(transferId).path("journals").path(0);

        assertThat(entries(journal)).containsExactlyInAnyOrder(
                "DEBIT " + from + " 101 RUB",
                "CREDIT " + to + " 100 RUB",
                "CREDIT FEES 1 RUB");
    }

    @Test
    void reversedTransferHasBothJournals() throws Exception {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer("1", from, to, "100");
        mockMvc.perform(post("/internal/transfers/{id}/reversal", transferId)
                        .header("X-Internal-Token", internalToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("initiatorId", ownerOf(from).toString()))))
                .andExpect(status().isCreated());

        JsonNode journals = ledgerOf(transferId).path("journals");

        assertThat(journals.size()).isEqualTo(2);
        assertThat(journals.path(0).path("kind").asText()).isEqualTo("TRANSFER");
        assertThat(journals.path(1).path("kind").asText()).isEqualTo("REVERSAL");
        assertThat(journals.path(1).path("reversesJournalId").asText())
                .isEqualTo(journals.path(0).path("id").asText());
        assertThat(entries(journals.path(1))).containsExactlyInAnyOrder(
                "CREDIT " + from + " 101 RUB",
                "DEBIT " + to + " 100 RUB",
                "DEBIT FEES 1 RUB");
    }

    /** Точный набор полей: остатки, id пользователей и ключи не должны появиться и позже. */
    @Test
    void responseContainsOnlyAllowedFields() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer("0", from, to, "40");

        JsonNode body = ledgerOf(transferId);

        assertThat(names(body)).containsExactlyInAnyOrder("transferId", "journals");
        JsonNode journal = body.path("journals").path(0);
        assertThat(names(journal)).containsExactlyInAnyOrder("id", "kind", "reversesJournalId", "createdAt", "entries");
        assertThat(names(journal.path("entries").path(0))).containsExactlyInAnyOrder(
                "id", "accountId", "systemAccount", "direction", "amount", "currency");
        assertThat(body.toString()).doesNotContain(ownerOf(from).toString(), ownerOf(to).toString());
    }

    @Test
    void unknownTransferHasEmptyJournals() throws Exception {
        JsonNode body = ledgerOf(UUID.randomUUID());

        assertThat(body.path("journals").isArray()).isTrue();
        assertThat(body.path("journals").size()).isZero();
    }

    private UUID transfer(String feePercent, UUID from, UUID to, String amount) {
        FeeProperties fees = new FeeProperties(new FeeProperties.Transfer(new BigDecimal(feePercent), Map.of()));
        TransferService service = new TransferService(accounts, transactions, audit, currencies, ledger, balanceCache,
                new TransferFeeCalculator(fees));
        UUID transferId = UUID.randomUUID();
        UUID initiator = ownerOf(from);
        new TransactionTemplate(txManager).executeWithoutResult(status ->
                service.transfer(transferId, initiator, from, to, new BigDecimal(amount), "RUB"));
        return transferId;
    }

    private JsonNode ledgerOf(UUID transferId) throws Exception {
        return body(mockMvc.perform(get("/internal/diagnostics/transfers/{id}/ledger", transferId)
                        .header(DiagnosticsTokenFilter.HEADER, diagnostics.apiToken()))
                .andExpect(status().isOk()));
    }

    /** Записи одной строкой «направление счёт сумма валюта»; сумма без хвостовых нулей. */
    private static List<String> entries(JsonNode journal) {
        List<String> result = new ArrayList<>();
        for (JsonNode entry : journal.path("entries")) {
            String account = entry.path("accountId").isNull()
                    ? entry.path("systemAccount").asText()
                    : entry.path("accountId").asText();
            result.add(entry.path("direction").asText() + " " + account + " "
                    + decimal(entry.path("amount")).stripTrailingZeros().toPlainString() + " "
                    + entry.path("currency").asText());
        }
        return result;
    }

    private static List<String> names(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
