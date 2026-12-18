package io.moneyflow.account.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.github.dockerjava.api.DockerClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.moneyflow.account.ratelimit.RateLimitProperties.Rule;
import io.moneyflow.account.ratelimit.RateLimiter.Decision;
import io.moneyflow.account.support.IntegrationTestBase;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

/**
 * Механизм лимитов против настоящего Redis. Лимитер собирается вручную с включёнными правилами: в общем контексте
 * они выключены. Правила получают уникальные имена, поэтому тесты не видят счётчиков друг друга.
 */
class RateLimiterTest extends IntegrationTestBase {

    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private Clock clock;
    @Autowired
    @Qualifier("redis")
    private GenericContainer<?> redisContainer;

    private final MeterRegistry meters = new SimpleMeterRegistry();

    private RateLimiter limiter(boolean enabled) {
        return new RateLimiter(redis, new RateLimitProperties(enabled, null, null, null, null), clock, meters);
    }

    private static String rule() {
        return "t" + UUID.randomUUID().toString().replace("-", "");
    }

    private double rejected(String rule) {
        var counter = meters.find(RateLimiter.REJECTED_METRIC).tag("rule", rule).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void allowsUpToTheLimit_thenRejectsWithRetryAfter() {
        RateLimiter limiter = limiter(true);
        String rule = rule();
        Rule limits = new Rule(3, Duration.ofMinutes(1));

        for (int i = 0; i < 3; i++) {
            assertThat(limiter.hit(rule, "u1", limits).allowed()).as("запрос %d", i + 1).isTrue();
        }
        Decision fourth = limiter.hit(rule, "u1", limits);

        assertThat(fourth.allowed()).isFalse();
        assertThat(fourth.retryAfterSeconds()).isBetween(1L, 60L);
        assertThat(limiter.hit(rule, "u1", limits).allowed()).as("отклонённые запросы тоже считаются").isFalse();
        assertThat(rejected(rule)).isEqualTo(2);
    }

    @Test
    void counterAlwaysHasTtlEqualToTheWindow() {
        RateLimiter limiter = limiter(true);
        String rule = rule();

        limiter.hit(rule, "u1", new Rule(5, Duration.ofSeconds(90)));

        Long ttl = redis.getExpire(RateLimiter.key(rule, "u1"), TimeUnit.MILLISECONDS);
        assertThat(ttl).isPositive().isLessThanOrEqualTo(90_000L);
    }

    @Test
    void rejectedRequests_doNotExtendTheWindow() {
        RateLimiter limiter = limiter(true);
        String rule = rule();
        Rule limits = new Rule(1, Duration.ofMinutes(1));
        limiter.hit(rule, "u1", limits);
        Long before = redis.getExpire(RateLimiter.key(rule, "u1"), TimeUnit.MILLISECONDS);

        limiter.hit(rule, "u1", limits);

        Long after = redis.getExpire(RateLimiter.key(rule, "u1"), TimeUnit.MILLISECONDS);
        assertThat(after).isLessThanOrEqualTo(before);
    }

    @Test
    void keyWithoutTtl_isRepaired() {
        RateLimiter limiter = limiter(true);
        String rule = rule();
        redis.opsForValue().set(RateLimiter.key(rule, "u1"), "5");   // как если бы PEXPIRE потерялся

        limiter.hit(rule, "u1", new Rule(100, Duration.ofSeconds(30)));

        assertThat(redis.getExpire(RateLimiter.key(rule, "u1"), TimeUnit.MILLISECONDS)).isPositive();
    }

    @Test
    void windowResets_afterItExpires() {
        RateLimiter limiter = limiter(true);
        String rule = rule();
        Rule limits = new Rule(1, Duration.ofSeconds(1));
        assertThat(limiter.hit(rule, "u1", limits).allowed()).isTrue();
        assertThat(limiter.hit(rule, "u1", limits).allowed()).isFalse();

        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(200))
                .untilAsserted(() -> assertThat(limiter.hit(rule, "u1", limits).allowed()).isTrue());
    }

    @Test
    void subjectsAndRules_doNotShareCounters() {
        RateLimiter limiter = limiter(true);
        String a = rule();
        String b = rule();
        Rule limits = new Rule(1, Duration.ofMinutes(1));

        assertThat(limiter.hit(a, "u1", limits).allowed()).isTrue();
        assertThat(limiter.hit(a, "u1", limits).allowed()).isFalse();

        assertThat(limiter.hit(a, "u2", limits).allowed()).as("другой субъект").isTrue();
        assertThat(limiter.hit(b, "u1", limits).allowed()).as("другое правило").isTrue();
    }

    @Test
    void concurrentRequests_neverExceedTheLimit() throws Exception {
        RateLimiter limiter = limiter(true);
        String rule = rule();
        Rule limits = new Rule(5, Duration.ofMinutes(1));

        List<Boolean> results = runConcurrently(20, i -> () -> limiter.hit(rule, "u1", limits).allowed());

        assertThat(results.stream().filter(allowed -> allowed).count()).isEqualTo(5);
    }

    @Test
    void require_throws429WithRetryAfter() {
        RateLimiter limiter = limiter(true);
        String rule = rule();
        Rule limits = new Rule(1, Duration.ofMinutes(1));
        limiter.require(rule, "u1", limits);

        assertThatThrownBy(() -> limiter.require(rule, "u1", limits))
                .isInstanceOfSatisfying(RateLimitExceededException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(429);
                    assertThat(e.getCode()).isEqualTo("RATE_LIMITED");
                    assertThat(e.getRetryAfterSeconds()).isBetween(1L, 60L);
                });
    }

    @Test
    void disabled_allowsEverything_andNeverTouchesRedis() {
        RateLimiter limiter = limiter(false);
        String rule = rule();

        for (int i = 0; i < 5; i++) {
            assertThat(limiter.hit(rule, "u1", new Rule(1, Duration.ofMinutes(1))).allowed()).isTrue();
        }

        assertThat(redis.hasKey(RateLimiter.key(rule, "u1"))).isFalse();
    }

    @Test
    void redisUnavailable_letsRequestsThrough_andCountsTheFailure() {
        RateLimiter limiter = limiter(true);
        String rule = rule();
        DockerClient docker = redisContainer.getDockerClient();
        String containerId = redisContainer.getContainerId();

        docker.pauseContainerCmd(containerId).exec();
        try {
            long started = System.nanoTime();
            Decision decision = limiter.hit(rule, "u1", new Rule(1, Duration.ofMinutes(1)));
            Decision second = limiter.hit(rule, "u1", new Rule(1, Duration.ofMinutes(1)));

            assertThat(decision.allowed()).isTrue();
            assertThat(second.allowed()).as("лимит без Redis не действует (fail-open)").isTrue();
            assertThat(Duration.ofNanos(System.nanoTime() - started)).as("таймаут, а не зависание")
                    .isLessThan(Duration.ofSeconds(15));
            assertThat(meters.get(RateLimiter.ERRORS_METRIC).tag("rule", rule).counter().count()).isEqualTo(2);
        } finally {
            docker.unpauseContainerCmd(containerId).exec();
        }

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            String after = rule();
            Rule limits = new Rule(1, Duration.ofMinutes(1));
            limiter.hit(after, "u1", limits);
            assertThat(limiter.hit(after, "u1", limits).allowed()).as("после возвращения Redis лимит снова действует")
                    .isFalse();
        });
    }

    @Test
    void emailFingerprint_isStable_caseInsensitiveByCaller_andDoesNotContainTheEmail() {
        String fp = RateLimiter.fingerprint("alice@example.com");

        assertThat(fp).hasSize(32).matches("[0-9a-f]{32}").doesNotContain("alice");
        assertThat(RateLimiter.fingerprint("alice@example.com")).isEqualTo(fp);
        assertThat(RateLimiter.fingerprint("bob@example.com")).isNotEqualTo(fp);
    }
}
