package io.moneyflow.account.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import io.moneyflow.account.audit.AuditActions;
import io.moneyflow.account.support.IntegrationTestBase;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.ResultActions;

/** HTTP-слой refresh-токенов: cookie, обновление, выход и единый 401. */
class AuthRefreshApiTest extends IntegrationTestBase {

    private static final String PASSWORD = "correct-horse-battery";
    private static final String COOKIE = "refresh_token";

    @Autowired
    private JwtDecoder jwtDecoder;

    private static String uniqueEmail() {
        return "refresh-" + UUID.randomUUID() + "@test.local";
    }

    private ResultActions credentials(String path, String email, String password) throws Exception {
        return mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password, "firstName", "Анна", "lastName", "Петрова"))));
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/auth/refresh").cookie(new Cookie(COOKIE, refreshToken)));
    }

    private ResultActions logout(String refreshToken) throws Exception {
        return mockMvc.perform(post("/auth/logout").cookie(new Cookie(COOKIE, refreshToken)));
    }

    /** Строка Set-Cookie с refresh-токеном, как её увидит браузер. */
    private static String setCookie(ResultActions result) {
        MockHttpServletResponse response = result.andReturn().getResponse();
        return response.getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(h -> h.startsWith(COOKIE + "="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("в ответе нет Set-Cookie " + COOKIE));
    }

    private static String tokenOf(ResultActions result) {
        String header = setCookie(result);
        return header.substring((COOKIE + "=").length(), header.indexOf(';'));
    }

    private static void assertCleared(ResultActions result) {
        String header = setCookie(result);
        assertThat(header).startsWith(COOKIE + "=;").contains("Max-Age=0").contains("Path=/auth");
    }

    private UUID userIdOf(String email) {
        return users.findByEmail(email).orElseThrow().getId();
    }

    private int liveTokens(UUID userId) {
        Integer n = jdbc.queryForObject(
                "select count(*) from refresh_tokens where user_id = ? and revoked_at is null and used_at is null",
                Integer.class, userId);
        return n == null ? 0 : n;
    }

    // ---- выдача -----------------------------------------------------------------------------------------------

    @Test
    void login_setsRestrictedCookie_andKeepsTokenOutOfBody() throws Exception {
        String email = uniqueEmail();
        credentials("/auth/register", email, PASSWORD).andExpect(status().isCreated());

        ResultActions login = credentials("/auth/login", email, PASSWORD).andExpect(status().isOk());

        String header = setCookie(login);
        assertThat(header).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/auth")
                .doesNotContain("Secure");
        long maxAge = Long.parseLong(header.replaceAll(".*Max-Age=(\\d+).*", "$1"));
        assertThat(maxAge).isBetween(7 * 24 * 3600L - 60, 7 * 24 * 3600L);
        JsonNode json = body(login);
        assertThat(json.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("userId", "accessToken", "tokenType", "expiresIn");
        assertThat(json.toString()).doesNotContain(tokenOf(login));
    }

    @Test
    void register_setsCookie() throws Exception {
        ResultActions register = credentials("/auth/register", uniqueEmail(), PASSWORD)
                .andExpect(status().isCreated());

        assertThat(setCookie(register)).contains("HttpOnly").contains("SameSite=Strict");
        assertThat(tokenOf(register)).hasSize(43);
    }

    @Test
    void failedLogin_setsNoCookie() throws Exception {
        ResultActions login = credentials("/auth/login", uniqueEmail(), PASSWORD).andExpect(status().isUnauthorized());

        assertThat(login.andReturn().getResponse().getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
    }

    // ---- обновление -------------------------------------------------------------------------------------------

    @Test
    void refresh_issuesNewAccessTokenAndRotatesCookie() throws Exception {
        String email = uniqueEmail();
        String first = tokenOf(credentials("/auth/register", email, PASSWORD));

        ResultActions refreshed = refresh(first)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900));

        JsonNode json = body(refreshed);
        Jwt jwt = jwtDecoder.decode(json.get("accessToken").asText());
        assertThat(jwt.getSubject()).isEqualTo(userIdOf(email).toString());
        assertThat(json.get("userId").asText()).isEqualTo(userIdOf(email).toString());
        String second = tokenOf(refreshed);
        assertThat(second).isNotEqualTo(first);
        assertThat(setCookie(refreshed)).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/auth");
        // цепочка продолжается: новый токен тоже обменивается
        refresh(second).andExpect(status().isOk());
    }

    @Test
    void refresh_ignoresStaleAuthorizationHeader() throws Exception {
        UUID someone = newUser();
        String token = tokenOf(credentials("/auth/register", uniqueEmail(), PASSWORD));

        mockMvc.perform(post("/auth/refresh").cookie(new Cookie(COOKIE, token))
                        .header(HttpHeaders.AUTHORIZATION, expiredBearer(someone)))
                .andExpect(status().isOk());
    }

    @Test
    void reusedToken_isRejected_revokesFamily_andIsAudited() throws Exception {
        String email = uniqueEmail();
        String first = tokenOf(credentials("/auth/register", email, PASSWORD));
        UUID userId = userIdOf(email);
        String second = tokenOf(refresh(first).andExpect(status().isOk()));

        ResultActions replay = refresh(first)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));

        assertCleared(replay);
        assertThat(countAudit(AuditActions.REFRESH_TOKEN_REUSE, userId)).isEqualTo(1);
        // токен, выданный до кражи, тоже отозван
        refresh(second).andExpect(status().isUnauthorized());
        assertThat(liveTokens(userId)).isZero();
    }

    @Test
    void everyRejection_looksTheSame() throws Exception {
        String email = uniqueEmail();
        String used = tokenOf(credentials("/auth/register", email, PASSWORD));
        refresh(used).andExpect(status().isOk());
        String expired = tokenOf(credentials("/auth/login", email, PASSWORD));
        jdbc.update("update refresh_tokens set created_at = now() - interval '2 hours', "
                + "expires_at = now() - interval '1 second' where user_id = ? and used_at is null", userIdOf(email));
        String revoked = tokenOf(credentials("/auth/login", email, PASSWORD));
        logout(revoked).andExpect(status().isNoContent());

        List<String> bodies = List.of(
                rejectedBody(mockMvc.perform(post("/auth/refresh"))),
                rejectedBody(refresh("not-a-token")),
                rejectedBody(refresh("A".repeat(43))),
                rejectedBody(refresh(used)),
                rejectedBody(refresh(expired)),
                rejectedBody(refresh(revoked)));

        assertThat(bodies).hasSize(6).allSatisfy(b -> assertThat(b).isEqualTo(bodies.get(0)));
    }

    /** Тело ошибки без полей, которые меняются от вызова к вызову. */
    private String rejectedBody(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized());
        assertCleared(result);
        JsonNode json = body(result);
        assertThat(json.get("code").asText()).isEqualTo("INVALID_REFRESH_TOKEN");
        return json.get("code").asText() + "|" + json.get("message").asText() + "|" + json.get("status");
    }

    // ---- выход ------------------------------------------------------------------------------------------------

    @Test
    void logout_revokesFamily_clearsCookie_andIsIdempotent() throws Exception {
        String email = uniqueEmail();
        String first = tokenOf(credentials("/auth/register", email, PASSWORD));
        UUID userId = userIdOf(email);
        String second = tokenOf(refresh(first).andExpect(status().isOk()));

        assertCleared(logout(second).andExpect(status().isNoContent()));

        refresh(second).andExpect(status().isUnauthorized());
        assertThat(liveTokens(userId)).isZero();
        assertThat(countAudit(AuditActions.REFRESH_TOKEN_REVOKE, userId)).isEqualTo(1);
        // повтор и запросы без токена не ошибка и не пишут аудит
        logout(second).andExpect(status().isNoContent());
        assertCleared(mockMvc.perform(post("/auth/logout")).andExpect(status().isNoContent()));
        assertThat(countAudit(AuditActions.REFRESH_TOKEN_REVOKE, userId)).isEqualTo(1);
    }

    @Test
    void logout_doesNotTouchOtherSessionsOfTheSameUser() throws Exception {
        String email = uniqueEmail();
        String phone = tokenOf(credentials("/auth/register", email, PASSWORD));
        String laptop = tokenOf(credentials("/auth/login", email, PASSWORD));

        logout(phone).andExpect(status().isNoContent());

        refresh(laptop).andExpect(status().isOk());
    }

    // ---- логи -------------------------------------------------------------------------------------------------

    @Test
    void tokenValue_neverReachesTheLogs() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            String email = uniqueEmail();
            String first = tokenOf(credentials("/auth/register", email, PASSWORD));
            String second = tokenOf(refresh(first).andExpect(status().isOk()));
            refresh(first).andExpect(status().isUnauthorized());   // reuse: в лог уходит предупреждение
            logout(second);

            assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
                    .noneMatch(m -> m.contains(first) || m.contains(second) || m.contains(first.substring(0, 10)));
        } finally {
            root.detachAppender(appender);
        }
    }
}
