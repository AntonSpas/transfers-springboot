package io.moneyflow.assistant.client;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.moneyflow.assistant.client.DiagnosticsException.Reason;
import io.moneyflow.assistant.client.DiagnosticsException.Service;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * Клиенты из настоящего контекста против подменного сервера из JDK. Тела ответов повторяют контракт сервисов ядра.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class DiagnosticsClientsTest {

    private static final String TOKEN = "test-diagnostics-token";
    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private record Received(String method, String path, String query, String token) {
    }

    private record Reply(int status, String body, Duration delay, String location) {
    }

    private static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();
    private static volatile Reply reply;
    private static final HttpServer SERVER = start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String url = "http://127.0.0.1:" + SERVER.getAddress().getPort();
        registry.add("app.services.transfer-url", () -> url);
        registry.add("app.services.account-url", () -> url);
        registry.add("app.services.notification-url", () -> url);
        registry.add("app.services.read-timeout", () -> "2s");
        registry.add("app.diagnostics.api-token", () -> TOKEN);
    }

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    @Autowired
    private TransferDiagnosticsClient transfers;
    @Autowired
    private LedgerDiagnosticsClient ledger;
    @Autowired
    private NotificationDiagnosticsClient notifications;
    @Autowired
    private RestClient.Builder builder;

    @BeforeEach
    void clean() {
        RECEIVED.clear();
        answer(200, "{}");
    }

    // ---------- разбор ответов ----------

    @Test
    void parsesTransfer() {
        answer(200, """
                {"id":"%s","status":"REVERSED","failureReason":null,"amount":10.5000,"fee":0.1100,"currency":"USD",
                 "fromAccountId":"%s","toAccountId":"%s","createdAt":"2026-12-01T10:00:00Z",
                 "updatedAt":"2026-12-01T10:05:00Z","reversedAt":"2026-12-01T10:05:00Z","retryAttempts":2,
                 "lastAttemptAt":null,"retryExhaustedAt":null,
                 "events":[{"id":"%s","type":"TransferReversed","createdAt":"2026-12-01T10:05:00Z",
                            "publishedAt":null,"attempts":1,"parkedAt":"2026-12-01T10:06:00Z","lastError":"boom"}]}
                """.formatted(ID, ID, OTHER, OTHER));

        TransferDiagnostics result = transfers.find(ID);

        assertThat(result.status()).isEqualTo("REVERSED");
        assertThat(result.amount()).isEqualByComparingTo("10.5");
        assertThat(result.fee()).isEqualByComparingTo("0.11");
        assertThat(result.reversedAt()).isEqualTo(Instant.parse("2026-12-01T10:05:00Z"));
        assertThat(result.retryAttempts()).isEqualTo(2);
        assertThat(result.events()).singleElement().satisfies(event -> {
            assertThat(event.id()).isEqualTo(OTHER);
            assertThat(event.publishedAt()).isNull();
            assertThat(event.parkedAt()).isNotNull();
            assertThat(event.lastError()).isEqualTo("boom");
        });
        assertThat(RECEIVED).containsExactly(
                new Received("GET", "/internal/diagnostics/transfers/" + ID, null, TOKEN));
    }

    @Test
    void parsesLedger() {
        answer(200, """
                {"transferId":"%s","journals":[{"id":"%s","kind":"TRANSFER","reversesJournalId":null,
                 "createdAt":"2026-12-01T10:00:00Z","entries":[
                   {"id":"%s","accountId":null,"systemAccount":"FEES","direction":"CREDIT","amount":0.1100,
                    "currency":"USD"}]}]}
                """.formatted(ID, OTHER, ID));

        LedgerDiagnostics result = ledger.find(ID);

        assertThat(result.journals()).singleElement().satisfies(journal -> {
            assertThat(journal.kind()).isEqualTo("TRANSFER");
            assertThat(journal.entries()).singleElement().satisfies(entry -> {
                assertThat(entry.systemAccount()).isEqualTo("FEES");
                assertThat(entry.accountId()).isNull();
                assertThat(entry.amount()).isEqualByComparingTo("0.11");
            });
        });
        assertThat(RECEIVED).containsExactly(
                new Received("GET", "/internal/diagnostics/transfers/" + ID + "/ledger", null, TOKEN));
    }

    @Test
    void parsesNotification() {
        answer(200, """
                [{"id":"%s","type":"TRANSFER_COMPLETED","status":"SENT","attempts":0,"nextAttemptAt":null,
                  "sentAt":"2026-12-01T10:00:01Z","sendingUntil":null,"lastError":null,
                  "createdAt":"2026-12-01T10:00:00Z"}]
                """.formatted(OTHER));

        assertThat(notifications.findBySourceEvent(ID)).singleElement().satisfies(notification -> {
            assertThat(notification.id()).isEqualTo(OTHER);
            assertThat(notification.status()).isEqualTo("SENT");
            assertThat(notification.sentAt()).isNotNull();
        });
        assertThat(RECEIVED).containsExactly(
                new Received("GET", "/internal/diagnostics/notifications", "sourceEventId=" + ID, TOKEN));
    }

    @Test
    void parsesTwoNotificationsOfASuccessfulTransfer() {
        answer(200, """
                [{"id":"%s","type":"TRANSFER_COMPLETED","status":"SENT","attempts":0,"nextAttemptAt":null,
                  "sentAt":"2026-12-01T10:00:01Z","sendingUntil":null,"lastError":null,
                  "createdAt":"2026-12-01T10:00:00Z"},
                 {"id":"%s","type":"TRANSFER_SENT","status":"FAILED","attempts":3,"nextAttemptAt":null,
                  "sentAt":null,"sendingUntil":null,"lastError":"канал недоступен",
                  "createdAt":"2026-12-01T10:00:00Z"}]
                """.formatted(OTHER, ID));

        assertThat(notifications.findBySourceEvent(ID)).hasSize(2)
                .extracting(NotificationDiagnostics::type).containsExactly("TRANSFER_COMPLETED", "TRANSFER_SENT");
    }

    @Test
    void emptyListsAreNotErrors() {
        answer(200, "[]");
        assertThat(notifications.findBySourceEvent(ID)).isEmpty();

        answer(200, "{\"transferId\":\"" + ID + "\",\"journals\":[]}");
        assertThat(ledger.find(ID).journals()).isEmpty();
    }

    // ---------- отказы ----------

    @Test
    void transferNotFoundNeedsItsErrorCode() {
        answer(404, "{\"status\":404,\"code\":\"TRANSFER_NOT_FOUND\"}");
        expect(() -> transfers.find(ID), Service.TRANSFER, Reason.NOT_FOUND);

        answer(404, "{\"status\":404,\"code\":\"NOT_FOUND\"}");
        expect(() -> transfers.find(ID), Service.TRANSFER, Reason.UNAVAILABLE);
    }

    @Test
    void notFoundFromOtherServicesMeansUnavailable() {
        answer(404, "{\"status\":404,\"code\":\"TRANSFER_NOT_FOUND\"}");

        expect(() -> ledger.find(ID), Service.ACCOUNT, Reason.UNAVAILABLE);
        expect(() -> notifications.findBySourceEvent(ID), Service.NOTIFICATION, Reason.UNAVAILABLE);
    }

    @Test
    void rejectedTokenIsDistinguished() {
        for (int status : new int[]{401, 403}) {
            answer(status, "{\"code\":\"UNAUTHORIZED\"}");

            expect(() -> transfers.find(ID), Service.TRANSFER, Reason.UNAUTHORIZED);
            expect(() -> ledger.find(ID), Service.ACCOUNT, Reason.UNAUTHORIZED);
            expect(() -> notifications.findBySourceEvent(ID), Service.NOTIFICATION, Reason.UNAUTHORIZED);
        }
    }

    @Test
    void serverErrorsAndUnreadableBodiesMeanUnavailable() {
        for (Reply bad : List.of(
                new Reply(500, "{}", Duration.ZERO, null),
                new Reply(503, "", Duration.ZERO, null),
                new Reply(200, "not json", Duration.ZERO, null),
                new Reply(200, "{}", Duration.ZERO, null),
                new Reply(200, "", Duration.ZERO, null))) {
            reply = bad;

            expect(() -> transfers.find(ID), Service.TRANSFER, Reason.UNAVAILABLE);
            expect(() -> ledger.find(ID), Service.ACCOUNT, Reason.UNAVAILABLE);
            expect(() -> notifications.findBySourceEvent(ID), Service.NOTIFICATION, Reason.UNAVAILABLE);
        }
    }

    @Test
    void slowResponseTimesOut() {
        reply = new Reply(200, "[]", Duration.ofSeconds(4), null);

        expect(() -> notifications.findBySourceEvent(ID), Service.NOTIFICATION, Reason.UNAVAILABLE);
    }

    @Test
    void refusedConnectionMeansUnavailable() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }
        URI url = URI.create("http://127.0.0.1:" + closedPort);
        ServicesProperties services = new ServicesProperties(url, url, url,
                Duration.ofSeconds(1), Duration.ofSeconds(1));
        TransferDiagnosticsClient unreachable = new TransferDiagnosticsClient(
                new DiagnosticsHttp(Service.TRANSFER, url, services, new DiagnosticsProperties(TOKEN), builder));

        expect(() -> unreachable.find(ID), Service.TRANSFER, Reason.UNAVAILABLE);
    }

    @Test
    void redirectIsNotFollowed() {
        reply = new Reply(302, "", Duration.ZERO, "/elsewhere");

        expect(() -> transfers.find(ID), Service.TRANSFER, Reason.UNAVAILABLE);

        assertThat(RECEIVED).extracting(Received::path).doesNotContain("/elsewhere");
    }

    private static void expect(ThrowingCallable call, Service service, Reason reason) {
        DiagnosticsException error = catchThrowableOfType(DiagnosticsException.class, call);

        assertThat(error).isNotNull();
        assertThat(error.service()).isEqualTo(service);
        assertThat(error.reason()).isEqualTo(reason);
        assertThat(error.getMessage()).doesNotContain(TOKEN);
    }

    private static void answer(int status, String body) {
        reply = new Reply(status, body, Duration.ZERO, null);
    }

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", DiagnosticsClientsTest::handle);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        Reply current = reply;
        RECEIVED.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                exchange.getRequestURI().getQuery(), exchange.getRequestHeaders().getFirst("X-Diagnostics-Token")));
        try (exchange) {
            Thread.sleep(current.delay());
            if (current.location() != null) {
                exchange.getResponseHeaders().set("Location", current.location());
            }
            byte[] bytes = current.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(current.status(), bytes.length == 0 ? -1 : bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
