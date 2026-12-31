package io.moneyflow.account.transfer;

import com.fasterxml.jackson.databind.JsonNode;
import io.moneyflow.account.auth.PublicNames;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.account.CurrencyRepository;
import io.moneyflow.account.cache.BalanceCache;
import io.moneyflow.account.common.GlobalExceptionHandler;
import io.moneyflow.account.fee.FeeProperties;
import io.moneyflow.account.fee.TransferFeeCalculator;
import io.moneyflow.account.ledger.LedgerService;
import io.moneyflow.account.support.IntegrationTestBase;
import io.moneyflow.account.transaction.AccountTransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Внутренний API перевода с комиссией: ответ, повтор, конфликт, нехватка из-за комиссии; история и баланс клиента.
 * <p>
 * Общий контекст тестов работает с нулевой ставкой, поэтому настоящий {@link InternalTransferController} создаётся
 * здесь поверх {@link TransferService} с нужной ставкой (за транзакцию отвечает тот же перехватчик, что и в приложении:
 * сервис оборачивается в прокси). Репозитории, ledger и база те же. Защита {@code /internal/**} проверяется в
 * {@code InternalApiSecurityTest}, здесь её нет.
 */
class InternalTransferFeeTest extends IntegrationTestBase {

    @Autowired
    AccountTransactionRepository transactions;
    @Autowired
    AuditService audit;
    @Autowired
    CurrencyRepository currencies;
    @Autowired
    LedgerService ledger;
    @Autowired
    BalanceCache balanceCache;
    @Autowired
    PlatformTransactionManager txManager;

    /** Контроллер на сервисе с заданной ставкой. */
    private MockMvc controller(String percent) {
        FeeProperties properties = new FeeProperties(
                new FeeProperties.Transfer(new BigDecimal(percent), Map.of()));
        TransferService target = new TransferService(accounts, transactions, audit, currencies, ledger, balanceCache,
                new TransferFeeCalculator(properties));
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource()));
        return MockMvcBuilders.standaloneSetup(new InternalTransferController((TransferService) proxy.getProxy(),
                        new PublicNames(users), new ReversalProperties(Duration.ofHours(24))))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .build();
    }

    private ResultActions transfer(MockMvc mvc, UUID transferId, UUID from, UUID to, String amount) throws Exception {
        String json = objectMapper.writeValueAsString(Map.of(
                "transferId", transferId.toString(),
                "initiatorId", ownerOf(from).toString(),
                "fromAccountId", from.toString(),
                "toAccountId", to.toString(),
                "amount", new BigDecimal(amount),
                "currency", "RUB"));
        return mvc.perform(post("/internal/transfers").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private int postings(UUID transferId) {
        Integer n = jdbc.queryForObject("select count(*) from account_transactions where transfer_id = ?",
                Integer.class, transferId);
        return n == null ? 0 : n;
    }

    // ------------------------------------------------------------------------------------------- ответ

    @Test
    void response_carriesAmountFeeAndPostings() throws Exception {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "20");
        UUID transferId = UUID.randomUUID();

        // 1% от 123,45 = 1,2345 → 1,23
        JsonNode json = body(transfer(controller("1"), transferId, from, to, "123.45")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.transferId").value(transferId.toString()))
                .andExpect(jsonPath("$.currency").value("RUB"))
                .andExpect(jsonPath("$.fromOwnerId").value(ownerOf(from).toString()))
                .andExpect(jsonPath("$.toOwnerId").value(ownerOf(to).toString()))
                .andExpect(jsonPath("$.debit.type").value("TRANSFER_DEBIT"))
                .andExpect(jsonPath("$.credit.type").value("TRANSFER_CREDIT")));

        assertThat(decimal(json.get("amount"))).isEqualByComparingTo("123.45");
        assertThat(decimal(json.get("fee"))).isEqualByComparingTo("1.23");
        // проводка списания ведёт сумму вместе с комиссией, зачисления — сумму перевода
        assertThat(decimal(json.get("debit").get("amount"))).isEqualByComparingTo("124.68");
        assertThat(decimal(json.get("debit").get("balanceAfter"))).isEqualByComparingTo("875.32");
        assertThat(decimal(json.get("credit").get("amount"))).isEqualByComparingTo("123.45");
        assertThat(decimal(json.get("credit").get("balanceAfter"))).isEqualByComparingTo("143.45");
        assertThat(balanceOf(from)).isEqualByComparingTo("875.32");
        assertThat(balanceOf(to)).isEqualByComparingTo("143.45");
        assertThat(postings(transferId)).isEqualTo(2);
        assertThat(countAudit("TRANSFER", transferId)).isEqualTo(1);
    }

    @Test
    void response_withZeroRate_hasZeroFeeAndPlainDebit() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");

        JsonNode json = body(transfer(controller("0"), UUID.randomUUID(), from, to, "30.25")
                .andExpect(status().isCreated()));

        assertThat(decimal(json.get("amount"))).isEqualByComparingTo("30.25");
        assertThat(decimal(json.get("fee"))).isEqualByComparingTo("0");
        assertThat(decimal(json.get("debit").get("amount"))).isEqualByComparingTo("30.25");
    }

    @Test
    void response_withFeeRoundedToZero_hasZeroFee() throws Exception {
        UUID from = newAccount("RUB", "10");
        UUID to = newAccount("RUB", "0");

        // 1% от 0,49 = 0,0049 → 0,00
        JsonNode json = body(transfer(controller("1"), UUID.randomUUID(), from, to, "0.49")
                .andExpect(status().isCreated()));

        assertThat(decimal(json.get("fee"))).isEqualByComparingTo("0");
        assertThat(balanceOf(from)).isEqualByComparingTo("9.51");
    }

    // ------------------------------------------------------------------------------------------- повтор

    @Test
    void repeat_returns200_andSameFee_evenAfterRateChange() throws Exception {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        JsonNode first = body(transfer(controller("1"), transferId, from, to, "123.45")
                .andExpect(status().isCreated()));

        JsonNode second = body(transfer(controller("5"), transferId, from, to, "123.45")
                .andExpect(status().isOk()));

        // время создания в первом ответе из памяти, во втором из БД (микросекунды): сравниваются значимые поля
        assertThat(second.get("transferId")).isEqualTo(first.get("transferId"));
        assertThat(second.get("debit").get("id")).isEqualTo(first.get("debit").get("id"));
        assertThat(second.get("credit").get("id")).isEqualTo(first.get("credit").get("id"));
        assertThat(decimal(second.get("amount"))).isEqualByComparingTo("123.45");
        assertThat(decimal(second.get("fee"))).isEqualByComparingTo("1.23");
        assertThat(decimal(second.get("debit").get("amount"))).isEqualByComparingTo("124.68");
        assertThat(balanceOf(from)).isEqualByComparingTo("875.32");
        assertThat(balanceOf(to)).isEqualByComparingTo("123.45");
        assertThat(postings(transferId)).isEqualTo(2);
        assertThat(countAudit("TRANSFER", transferId)).isEqualTo(1);
    }

    @Test
    void repeat_withDebitedTotalAsAmount_isConflict() throws Exception {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        transfer(controller("1"), transferId, from, to, "100.00").andExpect(status().isCreated());

        // списано 101,00, но переводилось 100,00: повтор с 101,00 — другой перевод
        transfer(controller("1"), transferId, from, to, "101.00")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSFER_CONFLICT"));

        assertThat(balanceOf(from)).isEqualByComparingTo("899.00");
        assertThat(balanceOf(to)).isEqualByComparingTo("100.00");
        assertThat(postings(transferId)).isEqualTo(2);
    }

    // ---------------------------------------------------------------------------- нехватка из-за комиссии

    @Test
    void insufficientBecauseOfFee_returns422_andChangesNothing() throws Exception {
        UUID from = newAccount("RUB", "100.00");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();

        transfer(controller("1"), transferId, from, to, "100.00")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));

        assertThat(balanceOf(from)).isEqualByComparingTo("100.00");
        assertThat(balanceOf(to)).isEqualByComparingTo("0");
        assertThat(postings(transferId)).isZero();
        assertThat(countAudit("TRANSFER", transferId)).isZero();
    }

    // ------------------------------------------------------------------------ история и баланс клиента

    @Test
    void history_showsDebitWithFee_andCreditWithoutIt() throws Exception {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        transfer(controller("1"), transferId, from, to, "123.45").andExpect(status().isCreated());

        // новые операции сверху: перевод идёт раньше пополнения
        JsonNode fromHistory = body(mockMvc.perform(get("/accounts/{id}/transactions", from)
                .header(HttpHeaders.AUTHORIZATION, ownerBearer(from))).andExpect(status().isOk()));
        JsonNode debit = fromHistory.get("content").get(0);
        assertThat(debit.get("type").asText()).isEqualTo("TRANSFER_DEBIT");
        assertThat(debit.get("transferId").asText()).isEqualTo(transferId.toString());
        assertThat(decimal(debit.get("amount"))).isEqualByComparingTo("124.68");
        assertThat(decimal(debit.get("balanceAfter"))).isEqualByComparingTo("875.32");
        assertThat(fromHistory.get("content").get(1).get("type").asText()).isEqualTo("DEPOSIT");

        JsonNode toHistory = body(mockMvc.perform(get("/accounts/{id}/transactions", to)
                .header(HttpHeaders.AUTHORIZATION, ownerBearer(to))).andExpect(status().isOk()));
        JsonNode credit = toHistory.get("content").get(0);
        assertThat(credit.get("type").asText()).isEqualTo("TRANSFER_CREDIT");
        assertThat(decimal(credit.get("amount"))).isEqualByComparingTo("123.45");
        assertThat(decimal(credit.get("balanceAfter"))).isEqualByComparingTo("123.45");
    }

    @Test
    void balanceEndpoint_returnsBalancesAfterFee() throws Exception {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        transfer(controller("1"), UUID.randomUUID(), from, to, "123.45").andExpect(status().isCreated());

        assertThat(decimal(body(mockMvc.perform(get("/accounts/{id}/balance", from)
                .header(HttpHeaders.AUTHORIZATION, ownerBearer(from))).andExpect(status().isOk())).get("balance")))
                .isEqualByComparingTo("875.32");
        assertThat(decimal(body(mockMvc.perform(get("/accounts/{id}/balance", to)
                .header(HttpHeaders.AUTHORIZATION, ownerBearer(to))).andExpect(status().isOk())).get("balance")))
                .isEqualByComparingTo("123.45");
    }
}
