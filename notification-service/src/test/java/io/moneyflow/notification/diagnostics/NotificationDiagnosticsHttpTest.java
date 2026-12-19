package io.moneyflow.notification.diagnostics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.moneyflow.notification.config.DiagnosticsProperties;
import io.moneyflow.notification.config.InternalApiProperties;
import io.moneyflow.notification.config.InternalApiTokenFilter;
import io.moneyflow.notification.notification.Notification;
import io.moneyflow.notification.notification.NotificationRepository;
import io.moneyflow.notification.notification.NotificationStatus;
import io.moneyflow.notification.notification.NotificationType;
import io.moneyflow.notification.support.JwtTestConfig;
import io.moneyflow.notification.support.PostgresTestConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Диагностика уведомлений и разделение токенов на настоящем Tomcat. Отдельный контекст нужен осознанно: MockMvc не
 * нормализует пути, поэтому попытки обхода через {@code ..} и {@code ;} на нём ничего не доказывают.
 * HttpClient из JDK отправляет такие пути без изменений.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.consumer.enabled=false",
        "app.dispatch.enabled=false"
})
@Import({PostgresTestConfig.class, JwtTestConfig.class})
class NotificationDiagnosticsHttpTest {

    private static final String PATH = "/internal/diagnostics/notifications";
    private static final Instant T0 = Instant.parse("2026-11-24T10:00:00Z");

    private final HttpClient client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .proxy(HttpClient.Builder.NO_PROXY)
            .build();

    @LocalServerPort
    private int port;
    @Autowired
    private NotificationRepository repository;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private InternalApiProperties internal;
    @Autowired
    private DiagnosticsProperties diagnostics;

    // ---------- состав ответа ----------

    @Test
    void returnsNotificationOfTheEventWithAllowedFieldsOnly() throws Exception {
        Notification notification = failed();

        HttpResponse<String> response = diagnose(notification.getSourceEventId());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode list = objectMapper.readTree(response.body());
        assertThat(list.size()).isEqualTo(1);
        JsonNode item = list.get(0);
        List<String> names = new ArrayList<>();
        item.fieldNames().forEachRemaining(names::add);
        assertThat(names).containsExactlyInAnyOrder("id", "type", "status", "attempts", "nextAttemptAt", "sentAt",
                "sendingUntil", "lastError", "createdAt");
        assertThat(item.path("id").asText()).isEqualTo(notification.getId().toString());
        assertThat(item.path("type").asText()).isEqualTo("TRANSFER_REVERSED");
        assertThat(item.path("status").asText()).isEqualTo("FAILED");
        assertThat(item.path("attempts").asInt()).isEqualTo(1);
        assertThat(item.path("lastError").asText()).isEqualTo("канал недоступен");
        assertThat(Instant.parse(item.path("createdAt").asText())).isEqualTo(T0);
        assertThat(response.body()).doesNotContain("секретный текст", notification.getUserId().toString());
    }

    @Test
    void unknownEventGivesEmptyList() throws Exception {
        HttpResponse<String> response = diagnose(UUID.randomUUID());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("[]");
    }

    @Test
    void returnsBothNotificationsOfASuccessfulTransfer() throws Exception {
        UUID eventId = UUID.randomUUID();
        repository.save(new Notification(UUID.randomUUID(), UUID.randomUUID(), NotificationType.TRANSFER_SENT,
                "отправителю", eventId, T0));
        repository.save(new Notification(UUID.randomUUID(), UUID.randomUUID(), NotificationType.TRANSFER_COMPLETED,
                "получателю", eventId, T0));

        JsonNode list = objectMapper.readTree(diagnose(eventId).body());

        assertThat(list.size()).isEqualTo(2);
        assertThat(list.get(0).path("type").asText()).isEqualTo("TRANSFER_COMPLETED");
        assertThat(list.get(1).path("type").asText()).isEqualTo("TRANSFER_SENT");
        assertThat(list.toString()).doesNotContain("отправителю").doesNotContain("получателю");
    }

    @Test
    void missingOrMalformedSourceEventIdGives400() throws Exception {
        for (String query : List.of("", "?sourceEventId=not-a-uuid")) {
            assertThat(send("GET", PATH + query, InternalApiTokenFilter.DIAGNOSTICS_HEADER, diagnostics.apiToken())
                    .statusCode()).as(query).isEqualTo(400);
        }
    }

    // ---------- токены ----------

    @Test
    void diagnosticsIsClosedForInternalToken() throws Exception {
        String path = PATH + "?sourceEventId=" + UUID.randomUUID();

        assertThat(send("GET", path, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", path, InternalApiTokenFilter.HEADER, internal.apiToken()).statusCode())
                .isEqualTo(401);
        assertThat(send("GET", path, InternalApiTokenFilter.DIAGNOSTICS_HEADER, internal.apiToken()).statusCode())
                .isEqualTo(401);
    }

    @Test
    void diagnosticsTokenCannotRetry() throws Exception {
        Notification notification = failed();

        for (String header : List.of(InternalApiTokenFilter.DIAGNOSTICS_HEADER, InternalApiTokenFilter.HEADER)) {
            assertThat(send("POST", "/internal/notifications/" + notification.getId() + "/retry", header,
                    diagnostics.apiToken()).statusCode()).isEqualTo(401);
            assertThat(send("POST", "/internal/notifications/retry-failed", header,
                    diagnostics.apiToken()).statusCode()).isEqualTo(401);
        }

        assertThat(statusOf(notification)).isEqualTo(NotificationStatus.FAILED);
    }

    // ---------- обход ----------

    /** {@code {id}} заменяется на id уведомления. 401 отвечает фильтр, 400 или 404 сам контейнер или MVC. */
    @ParameterizedTest
    @ValueSource(strings = {
            "/internal/diagnostics/../notifications/{id}/retry",
            "/internal/diagnostics/..;/notifications/{id}/retry",
            "/internal/diagnostics;x/../notifications/{id}/retry",
            "/internal/diagnostics/%2e%2e/notifications/{id}/retry",
            "/internal/diagnostics/../notifications/retry-failed",
            "/internal/notifications/{id}/retry;/internal/diagnostics/",
            "/internal;/notifications/{id}/retry",
            "//internal/notifications/{id}/retry",
            "/actuator/../internal/notifications/{id}/retry"
    })
    void pathTricksDoNotOpenRetry(String template) throws Exception {
        Notification notification = failed();
        String path = template.replace("{id}", notification.getId().toString());

        for (String header : List.of(InternalApiTokenFilter.DIAGNOSTICS_HEADER, InternalApiTokenFilter.HEADER)) {
            assertThat(send("POST", path, header, diagnostics.apiToken()).statusCode())
                    .as(header)
                    .isIn(400, 401, 404);
        }
        assertThat(send("POST", path, null, null).statusCode()).isIn(400, 401, 404);

        assertThat(statusOf(notification)).isEqualTo(NotificationStatus.FAILED);
    }

    /**
     * Нормализованный путь ведёт из диагностики наружу, значит токен диагностики там не действует: 401 отвечает
     * фильтр, 400 файервол Spring Security (он отклоняет {@code ..} до фильтров). Главное, что 200 не будет.
     */
    @Test
    void diagnosticsTokenDoesNotFollowDotSegmentsOutOfDiagnostics() throws Exception {
        assertThat(send("GET", "/internal/diagnostics/../notifications",
                InternalApiTokenFilter.DIAGNOSTICS_HEADER, diagnostics.apiToken()).statusCode()).isIn(400, 401);
    }

    private Notification failed() {
        Notification notification = new Notification(UUID.randomUUID(), UUID.randomUUID(),
                NotificationType.TRANSFER_REVERSED, "секретный текст", UUID.randomUUID(), T0);
        notification.claim(T0.plusSeconds(120));
        notification.markFailed("канал недоступен");
        return repository.save(notification);
    }

    private NotificationStatus statusOf(Notification notification) {
        return repository.findById(notification.getId()).orElseThrow().getStatus();
    }

    private HttpResponse<String> diagnose(UUID sourceEventId) throws IOException, InterruptedException {
        return send("GET", PATH + "?sourceEventId=" + sourceEventId,
                InternalApiTokenFilter.DIAGNOSTICS_HEADER, diagnostics.apiToken());
    }

    private HttpResponse<String> send(String method, String path, String header, String token)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (header != null) {
            request.header(header, token);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
