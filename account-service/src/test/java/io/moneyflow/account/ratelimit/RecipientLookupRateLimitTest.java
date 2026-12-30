package io.moneyflow.account.ratelimit;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.moneyflow.account.auth.PublicNames;
import io.moneyflow.account.account.RecipientLookupController;
import io.moneyflow.account.account.RecipientLookupService;
import io.moneyflow.account.common.GlobalExceptionHandler;
import io.moneyflow.account.ratelimit.RateLimitProperties.Rule;
import io.moneyflow.account.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.MethodParameter;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Правило {@code lookup}: контроллер собирается с малым лимитом поверх настоящих сервиса, базы и Redis (общий контекст
 * держит правила выключенными). Токен подменён аргументом {@code Jwt} из заголовка {@code X-Test-Sub}: фильтры
 * безопасности к лимиту отношения не имеют. Каждый тест использует своих «пользователей», счётчики не пересекаются.
 */
class RecipientLookupRateLimitTest extends IntegrationTestBase {

    @Autowired
    private RecipientLookupService service;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private Clock clock;

    /** Отдаёт {@code Jwt} с {@code sub} из заголовка X-Test-Sub. */
    private static final HandlerMethodArgumentResolver JWT_FROM_HEADER = new HandlerMethodArgumentResolver() {
        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return Jwt.class.equals(parameter.getParameterType());
        }

        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
                                      NativeWebRequest request, WebDataBinderFactory binderFactory) {
            Instant now = Instant.now();
            return new Jwt("t", now, now.plusSeconds(600), Map.of("alg", "none"),
                    Map.of("sub", request.getHeader("X-Test-Sub")));
        }
    };

    private MockMvc mvc(int limit) {
        RateLimitProperties props = new RateLimitProperties(true, null, null, null,
                new Rule(limit, Duration.ofMinutes(10)));
        RateLimiter limiter = new RateLimiter(redis, props, clock, new SimpleMeterRegistry());
        return MockMvcBuilders.standaloneSetup(new RecipientLookupController(service, limiter, props,
                        new PublicNames(users)))
                .setCustomArgumentResolvers(JWT_FROM_HEADER)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static ResultActions lookup(MockMvc mvc, UUID user, String email, String currency) throws Exception {
        return mvc.perform(get("/accounts/lookup").header("X-Test-Sub", user.toString())
                .param("email", email).param("currency", currency));
    }

    @Test
    void limitIsReachedAfterNRequestsWith429AndRetryAfter() throws Exception {
        MockMvc mvc = mvc(3);
        UUID user = UUID.randomUUID();
        UUID owner = newUser();
        newAccount(owner, "USD", "0");
        String email = users.findById(owner).orElseThrow().getEmail();

        for (int i = 0; i < 3; i++) {
            lookup(mvc, user, email, "USD").andExpect(status().isOk());
        }
        ResultActions limited = lookup(mvc, user, email, "USD")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        long retryAfter = Long.parseLong(limited.andReturn().getResponse().getHeader(HttpHeaders.RETRY_AFTER));
        assertThat(retryAfter).isBetween(1L, 600L);
    }

    @Test
    void failedAndInvalidRequestsCountToo() throws Exception {
        MockMvc mvc = mvc(3);
        UUID user = UUID.randomUUID();

        lookup(mvc, user, "nobody-" + UUID.randomUUID() + "@test.local", "USD").andExpect(status().isNotFound());
        lookup(mvc, user, "nobody-" + UUID.randomUUID() + "@test.local", "EUR").andExpect(status().isNotFound());
        lookup(mvc, user, "broken", "USD").andExpect(status().isBadRequest());

        lookup(mvc, user, "nobody@test.local", "USD").andExpect(status().isTooManyRequests());
    }

    @Test
    void limitComesBeforeTheLookupSoALimitedCallerLearnsNothing() throws Exception {
        MockMvc mvc = mvc(1);
        UUID user = UUID.randomUUID();
        UUID owner = newUser();
        newAccount(owner, "USD", "0");
        String existing = users.findById(owner).orElseThrow().getEmail();

        lookup(mvc, user, "nobody-" + UUID.randomUUID() + "@test.local", "USD").andExpect(status().isNotFound());

        String limitedExisting = lookup(mvc, user, existing, "USD").andExpect(status().isTooManyRequests())
                .andReturn().getResponse().getContentAsString();
        String limitedMissing = lookup(mvc, user, "nobody@test.local", "USD").andExpect(status().isTooManyRequests())
                .andReturn().getResponse().getContentAsString();
        assertThat(limitedExisting).doesNotContain(existing, owner.toString());
        assertThat(limitedMissing).contains("RATE_LIMITED");
    }

    @Test
    void limitIsPerUserNotPerEmail() throws Exception {
        MockMvc mvc = mvc(1);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        lookup(mvc, first, "a@test.local", "USD").andExpect(status().isNotFound());
        lookup(mvc, first, "b@test.local", "USD").andExpect(status().isTooManyRequests());
        lookup(mvc, second, "a@test.local", "USD").andExpect(status().isNotFound());
    }
}
