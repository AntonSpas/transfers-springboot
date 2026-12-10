package io.moneyflow.account.cache;

import io.moneyflow.account.support.IntegrationTestBase;
import io.moneyflow.account.transfer.ReversalInsufficientFundsException;
import io.moneyflow.account.transfer.TransferReversalService;
import io.moneyflow.account.transfer.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Кэш баланса и возврат перевода: после коммита в кэш попадают новые значения обоих счетов вместе с версией,
 * повтор и отказ кэш не трогают. Настоящие Redis и Postgres те же, что у {@link BalanceCacheTest}.
 */
class BalanceCacheReversalTest extends IntegrationTestBase {

    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private TransferService transfers;
    @Autowired
    private TransferReversalService reversals;

    private UUID transfer(UUID from, UUID to, String amount) {
        UUID transferId = UUID.randomUUID();
        transfers.transfer(transferId, ownerOf(from), from, to, new BigDecimal(amount), "RUB");
        return transferId;
    }

    @Test
    void reversal_writesNewValuesAndVersionsOfBothAccounts() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "5");
        UUID transferId = transfer(from, to, "40");
        balance(from).andExpect(status().isOk());
        balance(to).andExpect(status().isOk());
        long fromVersion = dbVersion(from);
        long toVersion = dbVersion(to);

        reversals.reverse(transferId, ownerOf(from));

        assertThat(dbVersion(from)).isGreaterThan(fromVersion);
        assertThat(dbVersion(to)).isGreaterThan(toVersion);
        assertThat(cachedBalance(from)).isEqualByComparingTo("100");
        assertThat(cachedBalance(to)).isEqualByComparingTo("5");
        assertThat(cachedVersion(from)).isEqualTo(dbVersion(from));
        assertThat(cachedVersion(to)).isEqualTo(dbVersion(to));
        assertThat(decimal(body(balance(from).andExpect(status().isOk())).get("balance"))).isEqualByComparingTo("100");
        assertThat(decimal(body(balance(to).andExpect(status().isOk())).get("balance"))).isEqualByComparingTo("5");
    }

    @Test
    void replay_doesNotChangeCacheOrVersion() {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer(from, to, "40");
        reversals.reverse(transferId, ownerOf(from));
        long version = dbVersion(from);
        long cachedBefore = cachedVersion(from);

        reversals.reverse(transferId, ownerOf(from));

        assertThat(dbVersion(from)).isEqualTo(version);
        assertThat(cachedVersion(from)).isEqualTo(cachedBefore);
        assertThat(cachedBalance(from)).isEqualByComparingTo("100");
    }

    @Test
    void refusedReversal_leavesWarmCacheAndVersionUntouched() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID third = newAccount("RUB", "0");
        UUID transferId = transfer(from, to, "40");
        transfer(to, third, "30");
        balance(to).andExpect(status().isOk());
        long version = dbVersion(to);
        long cachedBefore = cachedVersion(to);

        assertThatThrownBy(() -> reversals.reverse(transferId, ownerOf(from)))
                .isInstanceOf(ReversalInsufficientFundsException.class);

        assertThat(dbVersion(to)).isEqualTo(version);
        assertThat(cachedVersion(to)).isEqualTo(cachedBefore);
        assertThat(cachedBalance(to)).isEqualByComparingTo("10");
        assertThat(balanceOf(to)).isEqualByComparingTo("10");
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
