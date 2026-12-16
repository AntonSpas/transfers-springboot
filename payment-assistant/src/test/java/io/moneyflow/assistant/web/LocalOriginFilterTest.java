package io.moneyflow.assistant.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Проверка Origin на настоящем Tomcat: фильтр должен стоять и перед /mcp, и перед остальными путями. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LocalOriginFilterTest {

    private static final String INITIALIZE = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",
             "capabilities":{},"clientInfo":{"name":"test","version":"1"}}}
            """;

    @Value("${local.server.port}")
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void requestWithoutOriginPasses() throws Exception {
        assertThat(initialize(null)).isEqualTo(200);
        assertThat(health(null)).isEqualTo(200);
    }

    @Test
    void localOriginsPass() throws Exception {
        for (String origin : List.of("http://localhost", "http://localhost:3000", "https://127.0.0.1:8084",
                "http://[::1]:5173")) {
            assertThat(initialize(origin)).as(origin).isEqualTo(200);
        }
    }

    @Test
    void foreignOriginIsRejected() throws Exception {
        for (String origin : List.of("https://evil.example", "http://localhost.evil.example",
                "http://127.0.0.1@evil.example", "http://192.168.0.10", "null", "file://")) {
            assertThat(initialize(origin)).as(origin).isEqualTo(403);
            assertThat(health(origin)).as(origin).isEqualTo(403);
        }
    }

    @Test
    void parsesOnlyHttpOrigins() {
        assertThat(LocalOriginFilter.isLocal("http://LOCALHOST:8084")).isTrue();
        assertThat(LocalOriginFilter.isLocal("ftp://localhost")).isFalse();
        assertThat(LocalOriginFilter.isLocal("localhost")).isFalse();
        assertThat(LocalOriginFilter.isLocal("")).isFalse();
        assertThat(LocalOriginFilter.isLocal("http://local host")).isFalse();
    }

    private int initialize(String origin) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(url("/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(INITIALIZE)), origin);
    }

    private int health(String origin) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(url("/actuator/health")), origin);
    }

    private int send(HttpRequest.Builder request, String origin) throws IOException, InterruptedException {
        if (origin != null) {
            request.header("Origin", origin);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private URI url(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
