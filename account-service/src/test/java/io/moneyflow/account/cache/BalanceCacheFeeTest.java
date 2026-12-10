package io.moneyflow.account.cache;

import io.moneyflow.account.account.CurrencyRepository;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.fee.FeeProperties;
import io.moneyflow.account.fee.TransferFeeCalculator;
import io.moneyflow.account.ledger.LedgerService;
import io.moneyflow.account.support.IntegrationTestBase;
import io.moneyflow.account.transaction.AccountTransactionRepository;
import io.moneyflow.account.transfer.InsufficientFundsException;
import io.moneyflow.account.transfer.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Кэш баланса после перевода с комиссией: по смыслу ничего не меняется (после коммита в кэш попадают новые значения
 * обоих счетов вместе с версией), а повтор и отказ кэш не трогают. Сервис собирается со ставкой так же, как в
 * {@code TransferFeeTest}; настоящие Redis и Postgres те же, что у {@link BalanceCacheTest}.
 */
class BalanceCacheFeeTest extends IntegrationTestBase {

    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private AccountTransactionRepository transactions;
    @Autowired
    private AuditService audit;
    @Autowired
    private CurrencyRepository currencies;
    @Autowired
    private LedgerService ledger;
    @Autowired
    private BalanceCache cache;
    @Autowired
    private PlatformTransactionManager txManager;

    private TransferService service(String percent) {
        FeeProperties properties = new FeeProperties(new FeeProperties.Transfer(new BigDecimal(percent), Map.of()));
        return new TransferService(accounts, transactions, audit, currencies, ledger, cache,
                new TransferFeeCalculator(properties));
    }

    private void transfer(TransferService service, UUID transferId, UUID from, UUID to, String amount) {
        new TransactionTemplate(txManager).executeWithoutResult(status ->
                service.transfer(transferId, ownerOf(from), from, to, new BigDecimal(amount), "RUB"));
    }

    @Test
    void transferWithFee_writesNewValuesAndVersionsOfBothAccounts() throws Exception {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "10");
        long fromVersion = dbVersion(from);
        long toVersion = dbVersion(to);

        // 1% от 123,45 = 1,23: списано 124,68, зачислено 123,45
        transfer(service("1"), UUID.randomUUID(), from, to, "123.45");

        assertThat(dbVersion(from)).isGreaterThan(fromVersion);
        assertThat(dbVersion(to)).isGreaterThan(toVersion);
        assertThat(cachedBalance(from)).isEqualByComparingTo("875.32");
        assertThat(cachedBalance(to)).isEqualByComparingTo("133.45");
        assertThat(cachedVersion(from)).isEqualTo(dbVersion(from));
        assertThat(cachedVersion(to)).isEqualTo(dbVersion(to));
        assertThat(decimal(body(balance(from).andExpect(status().isOk())).get("balance"))).isEqualByComparingTo("875.32");
        assertThat(decimal(body(balance(to).andExpect(status().isOk())).get("balance"))).isEqualByComparingTo("133.45");
    }

    @Test
    void replay_doesNotChangeCacheOrVersion() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        transfer(service("1"), transferId, from, to, "123.45");
        long version = dbVersion(from);
        long cachedBefore = cachedVersion(from);

        transfer(service("5"), transferId, from, to, "123.45");

        assertThat(dbVersion(from)).isEqualTo(version);
        assertThat(cachedVersion(from)).isEqualTo(cachedBefore);
        assertThat(cachedBalance(from)).isEqualByComparingTo("875.32");
    }

    @Test
    void refusedBecauseOfFee_leavesWarmCacheAndVersionUntouched() throws Exception {
        UUID from = newAccount("RUB", "100.00");
        UUID to = newAccount("RUB", "0");
        balance(from).andExpect(status().isOk());
        long version = dbVersion(from);
        long cachedBefore = cachedVersion(from);

        assertThatThrownBy(() -> transfer(service("1"), UUID.randomUUID(), from, to, "100.00"))
                .isInstanceOf(InsufficientFundsException.class);

        assertThat(dbVersion(from)).isEqualTo(version);
        assertThat(cachedVersion(from)).isEqualTo(cachedBefore);
        assertThat(cachedBalance(from)).isEqualByComparingTo("100.00");
        assertThat(balanceOf(from)).isEqualByComparingTo("100.00");
    }

    // ------------------------------------------------------------------ помощники

    private ResultActions balance(UUID account) throws Exception {
        return mockMvc.perform(get("/accounts/{id}/balance", account)
                .header(HttpHeaders.AUTHORIZATION, ownerBearer(account)));
    }

    private long dbVersion(UUID account) {
        Long version = jdbc.queryForObject("select version from accounts where id = ?", Long.class, account);
        return version == null ? -1 : version;
    }

    private long cachedVersion(UUID account) {
        Object value = redis.opsForHash().get(BalanceCache.key(account), "version");
        assertThat(value).as("значение счёта %s в кэше", account).isNotNull();
        return Long.parseLong((String) value);
    }

    private BigDecimal cachedBalance(UUID account) {
        Object value = redis.opsForHash().get(BalanceCache.key(account), "balance");
        assertThat(value).as("значение счёта %s в кэше", account).isNotNull();
        return new BigDecimal((String) value);
    }
}
