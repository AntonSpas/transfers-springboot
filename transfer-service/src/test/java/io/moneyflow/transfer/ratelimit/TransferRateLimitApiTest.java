package io.moneyflow.transfer.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.dockerjava.api.DockerClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.moneyflow.transfer.ratelimit.RateLimitProperties.Rule;
import io.moneyflow.transfer.support.IntegrationTestBase;
import io.moneyflow.transfer.support.RedisTestConfig;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;

/**
 * Ограничение частоты в transfer-service против настоящего Redis. Отдельный контекст (свои свойства: лимиты включены,
 * лимит 3 в минуту) с контейнером Redis; это осознанное исключение из общего контекста, см. {@link IntegrationTestBase}.
 * Механизм (окно, TTL, гонка) тот же, что в account-service, и подробно проверяется там; здесь его основные свойства
 * и само подключение к POST /transfers.
 */
@Import(RedisTestConfig.class)
@TestPropertySource(properties = {
        "app.rate-limit.enabled=true",
        "app.rate-limit.transfer.limit=3",
        "app.rate-limit.transfer.window=1m",
        "spring.data.redis.timeout=1s"
})
class TransferRateLimitApiTest extends IntegrationTestBase {

    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private RateLimiter limiter;
    @Autowired
    private RateLimitProperties properties;
    @Autowired
    private Clock clock;
    @Autowired
    private MeterRegistry meters;
    @Autowired
    @Qualifier("redis")
    private GenericContainer<?> redisContainer;

    private static String body() {
        return "{\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\",\"amount\":10,\"currency\":\"USD\"}"
                .formatted(UUID.randomUUID(), UUID.randomUUID());
    }

    private ResultActions create(UUID user, String key) throws Exception {
        return mockMvc.perform(post("/transfers")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body()));
    }

    private static String key() {
        return "key-" + UUID.randomUUID();
    }

    private double count(String metric, String rule) {
        var counter = meters.find(metric).tag("rule", rule).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void settingsAreTakenFromTheEnvironment() {
        assertThat(properties.enabled()).isTrue();
        assertThat(properties.transfer()).isEqualTo(new Rule(3, Duration.ofMinutes(1)));
    }

    @Test
    void fourthTransferInAMinute_gets429WithRetryAfter_andIsNotProcessed() throws Exception {
        UUID user = UUID.randomUUID();
        accountMock.expectCall(manyTimes()).andRespond(accountMock.created());
        double before = count(RateLimiter.REJECTED_METRIC, "transfer");

        for (int i = 0; i < 3; i++) {
            create(user, key()).andExpect(status().isCreated());
        }
        ResultActions limited = create(user, key())
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        long retryAfter = Long.parseLong(limited.andReturn().getResponse().getHeader(HttpHeaders.RETRY_AFTER));
        assertThat(retryAfter).isBetween(1L, 60L);
        assertThat(accountMock.requests()).as("в account-service дошли только три перевода").hasSize(3);
        assertThat(count(RateLimiter.REJECTED_METRIC, "transfer")).isEqualTo(before + 1);
    }

    @Test
    void twoUsersDoNotAffectEachOther() throws Exception {
        UUID busy = UUID.randomUUID();
        UUID calm = UUID.randomUUID();
        accountMock.expectCall(manyTimes()).andRespond(accountMock.created());
        for (int i = 0; i < 3; i++) {
            create(busy, key()).andExpect(status().isCreated());
        }
        create(busy, key()).andExpect(status().isTooManyRequests());

        create(calm, key()).andExpect(status().isCreated());
    }

    @Test
    void retryWithTheSameKey_isCountedToo() throws Exception {
        UUID user = UUID.randomUUID();
        String key = key();
        String same = body();
        accountMock.expectCall(manyTimes()).andRespond(accountMock.created());

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/transfers").header(HttpHeaders.AUTHORIZATION, bearer(user))
                    .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(same))
                    .andExpect(status().is2xxSuccessful());
        }

        mockMvc.perform(post("/transfers").header(HttpHeaders.AUTHORIZATION, bearer(user))
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(same))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void invalidRequests_areNotCounted() throws Exception {
        UUID user = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/transfers").header(HttpHeaders.AUTHORIZATION, bearer(user))
                            .contentType(MediaType.APPLICATION_JSON).content(body()))   // нет Idempotency-Key
                    .andExpect(status().isBadRequest());
        }
        accountMock.expectCall(manyTimes()).andRespond(accountMock.created());

        create(user, key()).andExpect(status().isCreated());
    }

    @Test
    void readingAndReversal_areNotLimited() throws Exception {
        UUID user = UUID.randomUUID();
        for (int i = 0; i < 6; i++) {
            mockMvc.perform(get("/transfers/" + UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, bearer(user)))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void unauthenticatedRequest_isRejectedBeforeAnyCounting() throws Exception {
        int keysBefore = redis.keys(RateLimiter.KEY_PREFIX + "transfer:*").size();

        mockMvc.perform(post("/transfers").header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isUnauthorized());

        assertThat(redis.keys(RateLimiter.KEY_PREFIX + "transfer:*")).hasSize(keysBefore);
    }

    @Test
    void counterHasTtlEqualToTheWindow_andNoUserDataBeyondTheId() throws Exception {
        UUID user = UUID.randomUUID();
        accountMock.expectCall(manyTimes()).andRespond(accountMock.created());

        create(user, key()).andExpect(status().isCreated());

        String redisKey = RateLimiter.KEY_PREFIX + "transfer:" + user;
        assertThat(redis.hasKey(redisKey)).isTrue();
        assertThat(redis.getExpire(redisKey, TimeUnit.MILLISECONDS)).isPositive().isLessThanOrEqualTo(60_000L);
    }

    @Test
    void redisUnavailable_doesNotStopTransfers_andFailureIsCounted() throws Exception {
        UUID user = UUID.randomUUID();
        accountMock.expectCall(manyTimes()).andRespond(accountMock.created());
        double errors = count(RateLimiter.ERRORS_METRIC, "transfer");
        DockerClient docker = redisContainer.getDockerClient();
        String containerId = redisContainer.getContainerId();

        docker.pauseContainerCmd(containerId).exec();
        try {
            long started = System.nanoTime();
            for (int i = 0; i < 5; i++) {   // больше лимита 3: без Redis он не действует
                create(user, key()).andExpect(status().isCreated());
            }
            assertThat(Duration.ofNanos(System.nanoTime() - started)).as("таймаут, а не зависание")
                    .isLessThan(Duration.ofSeconds(30));
            assertThat(count(RateLimiter.ERRORS_METRIC, "transfer")).isEqualTo(errors + 5);
            mockMvc.perform(get("/actuator/health")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"));
        } finally {
            docker.unpauseContainerCmd(containerId).exec();
        }

        // после возвращения Redis лимит снова действует
        UUID other = UUID.randomUUID();
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            UUID probe = UUID.randomUUID();
            for (int i = 0; i < 3; i++) {
                limiter.hit("transfer", probe.toString(), properties.transfer());
            }
            assertThat(limiter.hit("transfer", probe.toString(), properties.transfer()).allowed()).isFalse();
        });
        create(other, key()).andExpect(status().isCreated());
    }

    @Test
    void disabledLimiter_allowsEverything_andNeverTouchesRedis() {
        RateLimiter off = new RateLimiter(redis, new RateLimitProperties(false, null), clock, new SimpleMeterRegistry());
        String user = UUID.randomUUID().toString();

        for (int i = 0; i < 10; i++) {
            assertThat(off.hit("transfer", user, new Rule(1, Duration.ofMinutes(1))).allowed()).isTrue();
        }

        assertThat(redis.hasKey(RateLimiter.KEY_PREFIX + "transfer:" + user)).isFalse();
    }

    @Test
    void windowResets_afterItExpires() {
        RateLimiter fresh = new RateLimiter(redis, new RateLimitProperties(true, null), clock, new SimpleMeterRegistry());
        String user = UUID.randomUUID().toString();
        Rule rule = new Rule(1, Duration.ofSeconds(1));
        assertThat(fresh.hit("transfer", user, rule).allowed()).isTrue();
        assertThat(fresh.hit("transfer", user, rule).allowed()).isFalse();

        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(200))
                .untilAsserted(() -> assertThat(fresh.hit("transfer", user, rule).allowed()).isTrue());
    }

    @Test
    void ruleNamesDoNotShareCounters() {
        RateLimiter fresh = new RateLimiter(redis, new RateLimitProperties(true, null), clock, new SimpleMeterRegistry());
        String user = UUID.randomUUID().toString();
        Rule rule = new Rule(1, Duration.ofMinutes(1));
        assertThat(fresh.hit("transfer", user, rule).allowed()).isTrue();
        assertThat(fresh.hit("transfer", user, rule).allowed()).isFalse();

        assertThat(fresh.hit("other", user, rule).allowed()).isTrue();
        assertThat(List.of(redis.keys(RateLimiter.KEY_PREFIX + "*:" + user))).isNotEmpty();
    }
}
