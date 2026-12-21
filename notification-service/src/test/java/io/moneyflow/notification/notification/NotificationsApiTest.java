package io.moneyflow.notification.notification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.moneyflow.notification.support.IntegrationTestBase;
import io.moneyflow.notification.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Публичный GET /notifications вместе с настоящей цепочкой безопасности, на настоящем PostgreSQL. */
class NotificationsApiTest extends IntegrationTestBase {

    private static final Instant T0 = Instant.parse("2026-11-24T10:00:00Z");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private NotificationRepository repository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TestTokens tokens;
    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM notifications");
    }

    private Notification seed(UUID userId, NotificationType type, String message, Instant createdAt) {
        return repository.save(new Notification(UUID.randomUUID(), userId, type, message, UUID.randomUUID(), createdAt));
    }

    private JsonNode getJson(String url, UUID user) throws Exception {
        MvcResult result = mvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, tokens.bearer(user)))
                .andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    @Test
    void requestWithoutTokenIsUnauthorizedInApiErrorFormat() throws Exception {
        mvc.perform(get("/notifications"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void badTokensAreUnauthorized() throws Exception {
        UUID user = UUID.randomUUID();
        List<String> bad = List.of(
                tokens.foreignBearer(user),
                tokens.expiredBearer(user),
                tokens.hs256Bearer(user),
                tokens.unsignedBearer(user),
                "Bearer not-a-jwt");
        for (String header : bad) {
            mvc.perform(get("/notifications").header(HttpHeaders.AUTHORIZATION, header))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        }
    }

    @Test
    void validSignatureWithNonUuidSubjectIsUnauthorized() throws Exception {
        mvc.perform(get("/notifications").header(HttpHeaders.AUTHORIZATION, tokens.bearerWithSubject("admin")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void userSeesOnlyOwnNotificationsNewestFirstWithOnlyPublicFields() throws Exception {
        UUID me = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        Notification old = seed(me, NotificationType.TRANSFER_COMPLETED, "старое", T0);
        Notification fresh = seed(me, NotificationType.TRANSFER_SENT, "новое", T0.plusSeconds(60));
        seed(other, NotificationType.TRANSFER_COMPLETED, "чужое", T0.plusSeconds(30));

        JsonNode body = getJson("/notifications", me);

        assertThat(body.get("totalElements").asLong()).isEqualTo(2);
        JsonNode content = body.get("content");
        assertThat(content).hasSize(2);
        assertThat(content.get(0).get("id").asText()).isEqualTo(fresh.getId().toString());
        assertThat(content.get(0).get("type").asText()).isEqualTo("TRANSFER_SENT");
        assertThat(content.get(0).get("message").asText()).isEqualTo("новое");
        assertThat(content.get(0).get("createdAt").asText()).isNotBlank();
        assertThat(content.get(1).get("id").asText()).isEqualTo(old.getId().toString());
        List<String> fields = new ArrayList<>();
        Iterator<String> names = content.get(0).fieldNames();
        names.forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("id", "type", "message", "createdAt");
    }

    @Test
    void notificationsAreListedRegardlessOfDeliveryStatus() throws Exception {
        UUID me = UUID.randomUUID();
        Notification failed = seed(me, NotificationType.TRANSFER_FAILED, "не вышло", T0);
        jdbc.update("UPDATE notifications SET status = 'FAILED' WHERE id = ?", failed.getId());
        seed(me, NotificationType.TRANSFER_REVERSED, "возврат", T0.plusSeconds(1));

        assertThat(getJson("/notifications", me).get("totalElements").asLong()).isEqualTo(2);
    }

    @Test
    void userWithoutNotificationsGetsEmptyPage() throws Exception {
        mvc.perform(get("/notifications").header(HttpHeaders.AUTHORIZATION, tokens.bearer(UUID.randomUUID())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
    }

    @Test
    void pagingWorksAndNewestStayFirstAcrossPages() throws Exception {
        UUID me = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            seed(me, NotificationType.TRANSFER_COMPLETED, "n" + i, T0.plusSeconds(i));
        }

        JsonNode first = getJson("/notifications?page=0&size=2", me);
        JsonNode last = getJson("/notifications?page=2&size=2", me);

        assertThat(first.get("totalPages").asInt()).isEqualTo(3);
        assertThat(first.get("content").get(0).get("message").asText()).isEqualTo("n4");
        assertThat(first.get("content").get(1).get("message").asText()).isEqualTo("n3");
        assertThat(last.get("content")).hasSize(1);
        assertThat(last.get("content").get(0).get("message").asText()).isEqualTo("n0");
    }

    @Test
    void pageSizeIsClampedAndNegativePageBecomesFirst() throws Exception {
        UUID me = UUID.randomUUID();
        seed(me, NotificationType.TRANSFER_COMPLETED, "x", T0);

        assertThat(getJson("/notifications?size=1000", me).get("size").asInt()).isEqualTo(100);
        assertThat(getJson("/notifications?size=0", me).get("size").asInt()).isEqualTo(1);
        assertThat(getJson("/notifications?page=-5", me).get("page").asInt()).isEqualTo(0);
    }

    @Test
    void clientCannotChooseSortOrder() throws Exception {
        UUID me = UUID.randomUUID();
        seed(me, NotificationType.TRANSFER_COMPLETED, "старое", T0);
        seed(me, NotificationType.TRANSFER_COMPLETED, "новое", T0.plusSeconds(5));

        JsonNode body = getJson("/notifications?sort=message,asc&sort=createdAt,asc", me);

        assertThat(body.get("content").get(0).get("message").asText()).isEqualTo("новое");
    }

    @Test
    void healthIsOpenWithoutToken() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void userTokenDoesNotOpenInternalApi() throws Exception {
        mvc.perform(get("/internal/diagnostics/notifications")
                        .header(HttpHeaders.AUTHORIZATION, tokens.bearer(UUID.randomUUID())))
                .andExpect(status().isUnauthorized());
    }
}
