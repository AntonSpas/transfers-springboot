package io.moneyflow.account.cache;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.dockerjava.api.DockerClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.moneyflow.account.account.Account;
import io.moneyflow.account.account.BalanceResponse;
import io.moneyflow.account.cache.BalanceCache.WriteResult;
import io.moneyflow.account.support.IntegrationTestBase;
import io.moneyflow.account.transfer.InsufficientFundsException;
import io.moneyflow.account.transfer.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Кэш баланса против настоящих Redis и Postgres. Счётчики метрик общие на весь контекст, поэтому проверяются
 * приросты, а не абсолютные значения. Прогретый кэш: пополнение при создании счёта уже записывает значение после коммита.
 */
class BalanceCacheTest extends IntegrationTestBase {

    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private BalanceCache cache;
    @Autowired
    private MeterRegistry meters;
    @Autowired
    private TransferService transferService;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    @Qualifier("redis")
    private GenericContainer<?> redisContainer;

    // ------------------------------------------------------------------ чтение: промах и попадание

    @Test
    void miss_fillsCache_thenSecondReadIsHit() throws Exception {
        UUID account = newAccount("USD", "100");
        redis.delete(BalanceCache.key(account));
        double misses = count(BalanceCache.REQUESTS_METRIC, "miss");
        double hits = count(BalanceCache.REQUESTS_METRIC, "hit");

        JsonNode first = body(balance(account).andExpect(status().isOk()));
        assertThat(decimal(first.get("balance"))).isEqualByComparingTo("100");
        assertThat(count(BalanceCache.REQUESTS_METRIC, "miss")).isEqualTo(misses + 1);
        assertThat(cachedVersion(account)).isEqualTo(dbVersion(account));
        Long ttlMillis = redis.getExpire(BalanceCache.key(account), TimeUnit.MILLISECONDS);
        assertThat(ttlMillis).isPositive().isLessThanOrEqualTo(30_000L);

        JsonNode second = body(balance(account).andExpect(status().isOk()));
        assertThat(second).isEqualTo(first);
        assertThat(count(BalanceCache.REQUESTS_METRIC, "hit")).isEqualTo(hits + 1);
        assertThat(count(BalanceCache.REQUESTS_METRIC, "miss")).isEqualTo(misses + 1);
    }

    @Test
    void missingAccount_isNotCached() throws Exception {
        UUID missing = UUID.randomUUID();

        mockMvc.perform(get("/accounts/{id}/balance", missing).header(HttpHeaders.AUTHORIZATION, bearer(newUser())))
                .andExpect(status().isNotFound());

        assertThat(redis.hasKey(BalanceCache.key(missing))).isFalse();
    }

    // ------------------------------------------------------------------ свежесть

    @Test
    void depositCommit_writesNewValue_andReadIsFreshHit() throws Exception {
        UUID account = newAccount("USD", "100");
        assertThat(cachedVersion(account)).as("значение записано после коммита первого пополнения")
                .isEqualTo(dbVersion(account));
        double hits = count(BalanceCache.REQUESTS_METRIC, "hit");

        accountService.depositByUser(account, ownerOf(account), new BigDecimal("25"), UUID.randomUUID().toString());

        JsonNode response = body(balance(account).andExpect(status().isOk()));
        assertThat(decimal(response.get("balance"))).isEqualByComparingTo("125");
        assertThat(count(BalanceCache.REQUESTS_METRIC, "hit")).as("ответ из кэша, не из базы").isEqualTo(hits + 1);
        assertThat(cachedVersion(account)).isEqualTo(dbVersion(account));
    }

    @Test
    void transferCommit_writesNewValuesOfBothAccounts() throws Exception {
        UUID from = newAccount("USD", "100");
        UUID to = newAccount("USD", "10");
        double hits = count(BalanceCache.REQUESTS_METRIC, "hit");

        transferService.transfer(UUID.randomUUID(), ownerOf(from), from, to, new BigDecimal("30"), "USD");

        assertThat(decimal(body(balance(from).andExpect(status().isOk())).get("balance"))).isEqualByComparingTo("70");
        assertThat(decimal(body(balance(to).andExpect(status().isOk())).get("balance"))).isEqualByComparingTo("40");
        assertThat(count(BalanceCache.REQUESTS_METRIC, "hit")).isEqualTo(hits + 2);
        assertThat(cachedVersion(from)).isEqualTo(dbVersion(from));
        assertThat(cachedVersion(to)).isEqualTo(dbVersion(to));
    }

    @Test
    void accountVersion_growsOnDepositAndOnTransfer() {
        UUID from = newAccount("USD", "100");
        UUID to = newAccount("USD", "10");
        long fromBefore = dbVersion(from);
        long toBefore = dbVersion(to);

        accountService.deposit(to, new BigDecimal("5"), UUID.randomUUID().toString());
        long toAfterDeposit = dbVersion(to);
        assertThat(toAfterDeposit).as("пополнение").isGreaterThan(toBefore);

        transferService.transfer(UUID.randomUUID(), ownerOf(from), from, to, new BigDecimal("1"), "USD");
        assertThat(dbVersion(from)).as("списание при переводе").isGreaterThan(fromBefore);
        assertThat(dbVersion(to)).as("зачисление при переводе").isGreaterThan(toAfterDeposit);
    }

    @Test
    void olderVersion_neverOverwritesNewer() {
        UUID account = newAccount("USD", "100");
        UUID owner = ownerOf(account);
        // «читатель» прочитал счёт из базы и ещё не успел записать значение в кэш
        Account oldSnapshot = accounts.findById(account).orElseThrow();
        accountService.depositByUser(account, owner, new BigDecimal("10"), UUID.randomUUID().toString());
        long newVersion = dbVersion(account);
        assertThat(oldSnapshot.getVersion()).isLessThan(newVersion);
        double stale = count(BalanceCache.WRITES_METRIC, "stale");

        assertThat(cache.putIfNewer(oldSnapshot)).isEqualTo(WriteResult.STALE);
        assertThat(cache.putIfNewer(account, owner, "USD", new BigDecimal("1"), newVersion))
                .as("равная версия тоже не проходит").isEqualTo(WriteResult.STALE);

        assertThat(count(BalanceCache.WRITES_METRIC, "stale")).isEqualTo(stale + 2);
        assertThat(cachedBalance(account)).isEqualByComparingTo("110");
        assertThat(cachedVersion(account)).isEqualTo(newVersion);

        assertThat(cache.putIfNewer(account, owner, "USD", new BigDecimal("111"), newVersion + 1))
                .isEqualTo(WriteResult.STORED);
        assertThat(cachedBalance(account)).isEqualByComparingTo("111");
        redis.delete(BalanceCache.key(account));
    }

    @Test
    void concurrentDepositsAndReads_leaveCacheEqualToDatabase() throws Exception {
        UUID account = newAccount("USD", "0");
        UUID owner = ownerOf(account);

        runConcurrently(30, i -> () -> {
            if (i % 3 == 0) {
                balance(account);
                return null;
            }
            accountService.depositByUser(account, owner, new BigDecimal("1"), UUID.randomUUID().toString());
            return null;
        });

        assertThat(cachedVersion(account)).isEqualTo(dbVersion(account));
        assertThat(cachedBalance(account)).isEqualByComparingTo(balanceOf(account));
        assertThat(balanceOf(account)).isEqualByComparingTo("20");
    }

    // ------------------------------------------------------------------ откат и отказы не меняют кэш

    @Test
    void rolledBackTransaction_doesNotChangeCache() {
        UUID account = newAccount("USD", "100");
        long version = cachedVersion(account);

        TransactionTemplate template = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> template.executeWithoutResult(status -> {
            accountService.deposit(account, new BigDecimal("10"), UUID.randomUUID().toString());
            throw new IllegalStateException("откат");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(balanceOf(account)).isEqualByComparingTo("100");
        assertThat(cachedBalance(account)).isEqualByComparingTo("100");
        assertThat(cachedVersion(account)).isEqualTo(version);
    }

    @Test
    void rejectedTransfer_doesNotChangeCache() {
        UUID from = newAccount("USD", "5");
        UUID to = newAccount("USD", "0");
        long fromVersion = cachedVersion(from);

        assertThatThrownBy(() -> transferService.transfer(
                UUID.randomUUID(), ownerOf(from), from, to, new BigDecimal("50"), "USD"))
                .isInstanceOf(InsufficientFundsException.class);

        assertThat(cachedBalance(from)).isEqualByComparingTo("5");
        assertThat(cachedVersion(from)).isEqualTo(fromVersion);
    }

    // ------------------------------------------------------------------ владелец

    @Test
    void foreignUser_isForbidden_evenWhenCacheIsWarm() throws Exception {
        UUID account = newAccount("USD", "100");
        UUID stranger = newUser();
        double hits = count(BalanceCache.REQUESTS_METRIC, "hit");

        mockMvc.perform(get("/accounts/{id}/balance", account).header(HttpHeaders.AUTHORIZATION, bearer(stranger)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(count(BalanceCache.REQUESTS_METRIC, "hit")).as("отказ выдан при попадании в кэш").isEqualTo(hits + 1);
        balance(account).andExpect(status().isOk());
    }

    @Test
    void foreignUser_withColdCache_isForbidden_andNothingIsCached() throws Exception {
        UUID account = newAccount("USD", "100");
        redis.delete(BalanceCache.key(account));

        mockMvc.perform(get("/accounts/{id}/balance", account).header(HttpHeaders.AUTHORIZATION, bearer(newUser())))
                .andExpect(status().isForbidden());

        assertThat(redis.hasKey(BalanceCache.key(account))).isFalse();
    }

    // ------------------------------------------------------------------ повреждённая запись

    @Test
    void corruptEntry_isTreatedAsError_andReadComesFromDatabase() throws Exception {
        UUID account = newAccount("USD", "100");
        redis.opsForHash().putAll(BalanceCache.key(account),
                Map.of("owner", "не-uuid", "currency", "USD", "balance", "x", "version", "1"));
        double errors = count(BalanceCache.REQUESTS_METRIC, "error");

        JsonNode response = body(balance(account).andExpect(status().isOk()));

        assertThat(decimal(response.get("balance"))).isEqualByComparingTo("100");
        assertThat(count(BalanceCache.REQUESTS_METRIC, "error")).isEqualTo(errors + 1);
        assertThat(cachedBalance(account)).as("битая запись перезаписана значением из базы").isEqualByComparingTo("100");
    }

    // ------------------------------------------------------------------ Redis недоступен

    @Test
    void redisUnavailable_doesNotBreakReadsDepositsOrHealth() throws Exception {
        UUID account = newAccount("USD", "100");
        UUID owner = ownerOf(account);
        double readErrors = count(BalanceCache.REQUESTS_METRIC, "error");
        double writeErrors = count(BalanceCache.WRITES_METRIC, "error");
        DockerClient docker = redisContainer.getDockerClient();
        String containerId = redisContainer.getContainerId();

        docker.pauseContainerCmd(containerId).exec();
        try {
            long started = System.nanoTime();
            JsonNode response = body(balance(account).andExpect(status().isOk()));
            assertThat(decimal(response.get("balance"))).isEqualByComparingTo("100");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).as("таймаут, а не зависание")
                    .isLessThan(Duration.ofSeconds(10));
            assertThat(count(BalanceCache.REQUESTS_METRIC, "error")).isEqualTo(readErrors + 1);

            accountService.depositByUser(account, owner, new BigDecimal("7"), UUID.randomUUID().toString());
            assertThat(balanceOf(account)).as("деньги записаны, ошибка кэша не откатила операцию")
                    .isEqualByComparingTo("107");
            assertThat(count(BalanceCache.WRITES_METRIC, "error")).isEqualTo(writeErrors + 1);

            mockMvc.perform(get("/actuator/health")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"));
        } finally {
            docker.unpauseContainerCmd(containerId).exec();
        }

        // после возвращения Redis кэш снова работает (старое значение могло остаться до конца TTL: так и задумано)
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            redis.delete(BalanceCache.key(account));
            JsonNode response = body(balance(account).andExpect(status().isOk()));
            assertThat(decimal(response.get("balance"))).isEqualByComparingTo("107");
            assertThat(cachedBalance(account)).isEqualByComparingTo("107");
        });
    }

    // ------------------------------------------------------------------ выключенный кэш и параметры

    @Test
    void disabledCache_readsFromDatabase_andNeverTouchesRedis() {
        BalanceCacheProperties off = new BalanceCacheProperties(false, Duration.ofSeconds(30));
        BalanceCache disabled = new BalanceCache(redis, off, Clock.systemUTC(), new SimpleMeterRegistry());
        BalanceQueryService service = new BalanceQueryService(accountService, disabled);
        UUID account = newAccount("USD", "100");
        redis.delete(BalanceCache.key(account));

        BalanceResponse response = service.getBalance(account, ownerOf(account));
        disabled.storeAfterCommit(accounts.findById(account).orElseThrow());

        assertThat(response.balance()).isEqualByComparingTo("100");
        assertThat(redis.hasKey(BalanceCache.key(account))).isFalse();
    }

    @Test
    void invalidTtl_isRejected() {
        assertThatThrownBy(() -> new BalanceCacheProperties(true, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("app.balance-cache.ttl");
        assertThatThrownBy(() -> new BalanceCacheProperties(false, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BalanceCacheProperties(true, Duration.ofNanos(500)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------------ помощники

    private ResultActions balance(UUID account) throws Exception {
        return mockMvc.perform(get("/accounts/{id}/balance", account)
                .header(HttpHeaders.AUTHORIZATION, ownerBearer(account)));
    }

    private double count(String metric, String result) {
        return meters.get(metric).tag("result", result).counter().count();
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
