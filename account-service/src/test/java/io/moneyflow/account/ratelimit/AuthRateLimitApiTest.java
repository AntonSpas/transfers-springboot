package io.moneyflow.account.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.moneyflow.account.auth.AuthController;
import io.moneyflow.account.auth.AuthRateLimits;
import io.moneyflow.account.auth.AuthService;
import io.moneyflow.account.auth.RefreshCookies;
import io.moneyflow.account.common.GlobalExceptionHandler;
import io.moneyflow.account.ratelimit.RateLimitProperties.Rule;
import io.moneyflow.account.support.IntegrationTestBase;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * /auth/* с ограничением частоты. Контроллер собирается с малыми лимитами поверх настоящих AuthService, Redis и
 * GlobalExceptionHandler (общий контекст держит правила выключенными, см. IntegrationTestBase). Фильтры безопасности
 * не участвуют: они к лимитам отношения не имеют. Каждый тест использует свой «адрес», поэтому счётчики не пересекаются.
 */
class AuthRateLimitApiTest extends IntegrationTestBase {

    private static final String PASSWORD = "correct-horse-battery";

    @Autowired
    private AuthService authService;
    @Autowired
    private RefreshCookies cookies;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private Clock clock;

    private MockMvc mvc(int loginLimit, int registerLimit, int refreshLimit) {
        RateLimitProperties props = new RateLimitProperties(true,
                new Rule(loginLimit, Duration.ofMinutes(15)),
                new Rule(registerLimit, Duration.ofHours(1)),
                new Rule(refreshLimit, Duration.ofMinutes(1)),
                null);
        RateLimiter limiter = new RateLimiter(redis, props, clock, new SimpleMeterRegistry());
        return MockMvcBuilders
                .standaloneSetup(new AuthController(authService, cookies, new AuthRateLimits(limiter, props)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private static String address() {
        return "10." + (int) (Math.random() * 250) + "." + (int) (Math.random() * 250) + "."
                + (int) (Math.random() * 250);
    }

    private ResultActions credentials(MockMvc mvc, String path, String address, String email) throws Exception {
        return mvc.perform(post(path).with(from(address)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD,
                        "firstName", "Анна", "lastName", "Петрова"))));
    }

    private static String email() {
        return "limit-" + UUID.randomUUID() + "@test.local";
    }

    @Test
    void login_isLimitedPerAddressAndEmail_with429AndRetryAfter() throws Exception {
        MockMvc mvc = mvc(3, 100, 100);
        String address = address();
        String email = email();

        for (int i = 0; i < 3; i++) {
            credentials(mvc, "/auth/login", address, email).andExpect(status().isUnauthorized());
        }
        ResultActions limited = credentials(mvc, "/auth/login", address, email)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        long retryAfter = Long.parseLong(limited.andReturn().getResponse().getHeader(HttpHeaders.RETRY_AFTER));
        assertThat(retryAfter).isBetween(1L, 15 * 60L);
        // другая почта с того же адреса и та же почта с другого адреса не затронуты
        credentials(mvc, "/auth/login", address, email()).andExpect(status().isUnauthorized());
        credentials(mvc, "/auth/login", address(), email).andExpect(status().isUnauthorized());
    }

    @Test
    void login_emailCaseDoesNotHelpToDodgeTheLimit() throws Exception {
        MockMvc mvc = mvc(1, 100, 100);
        String address = address();
        String email = email();

        credentials(mvc, "/auth/login", address, email).andExpect(status().isUnauthorized());

        credentials(mvc, "/auth/login", address, email.toUpperCase()).andExpect(status().isTooManyRequests());
    }

    @Test
    void login_countsSuccessfulAttemptsToo() throws Exception {
        MockMvc mvc = mvc(2, 100, 100);
        String address = address();
        String email = email();
        credentials(mvc, "/auth/register", address(), email).andExpect(status().isCreated());

        credentials(mvc, "/auth/login", address, email).andExpect(status().isOk());
        credentials(mvc, "/auth/login", address, email).andExpect(status().isOk());

        credentials(mvc, "/auth/login", address, email).andExpect(status().isTooManyRequests());
    }

    @Test
    void register_isLimitedPerAddress() throws Exception {
        MockMvc mvc = mvc(100, 2, 100);
        String address = address();

        credentials(mvc, "/auth/register", address, email()).andExpect(status().isCreated());
        credentials(mvc, "/auth/register", address, email()).andExpect(status().isCreated());
        ResultActions limited = credentials(mvc, "/auth/register", address, email())
                .andExpect(status().isTooManyRequests());

        assertThat(limited.andReturn().getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNotNull();
        credentials(mvc, "/auth/register", address(), email()).andExpect(status().isCreated());
    }

    @Test
    void refresh_isLimitedPerAddress() throws Exception {
        MockMvc mvc = mvc(100, 100, 2);
        String address = address();

        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/auth/refresh").with(from(address)).cookie(new Cookie("refresh_token", "x")))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/auth/refresh").with(from(address)).cookie(new Cookie("refresh_token", "x")))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    @Test
    void logout_isNotLimited() throws Exception {
        MockMvc mvc = mvc(1, 1, 1);
        String address = address();

        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/auth/logout").with(from(address))).andExpect(status().isNoContent());
        }
    }

    @Test
    void emailIsNeverStoredInRedisInPlainText() throws Exception {
        MockMvc mvc = mvc(5, 100, 100);
        String address = address();
        String email = email();

        credentials(mvc, "/auth/login", address, email).andExpect(status().isUnauthorized());

        var keys = redis.keys(RateLimiter.KEY_PREFIX + "login:" + address + ":*");
        assertThat(keys).hasSize(1).allSatisfy(k -> assertThat(k).doesNotContain("limit-").doesNotContain("@"));
    }

    @Test
    void invalidBody_isNotCounted() throws Exception {
        MockMvc mvc = mvc(1, 100, 100);
        String address = address();

        mvc.perform(post("/auth/login").with(from(address)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest());

        credentials(mvc, "/auth/login", address, email()).andExpect(status().isUnauthorized());
    }
}
