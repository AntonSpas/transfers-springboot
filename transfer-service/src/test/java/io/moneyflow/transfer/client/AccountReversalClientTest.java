package io.moneyflow.transfer.client;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.test.web.client.response.DefaultResponseCreator;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

/** Формат запроса возврата, разбор ответа, отображение ошибок и повтор. Пауза между попытками обнулена. */
class AccountReversalClientTest {

    private static final String BASE_URL = "http://account-service:8080";
    private static final String SECRET = "internal-secret";

    private final UUID transferId = UUID.randomUUID();
    private final UUID initiatorId = UUID.randomUUID();
    private MockRestServiceServer server;
    private AccountReversalClient client;

    @BeforeEach
    void setUp() {
        build(3);
    }

    private void build(int maxAttempts) {
        AccountClientProperties props = new AccountClientProperties(BASE_URL, SECRET,
                Duration.ofSeconds(2), Duration.ofSeconds(5), maxAttempts, Duration.ZERO);
        RestClient.Builder builder = AccountClientConfig.configure(RestClient.builder(), props);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new AccountReversalClient(builder.build(), props);
    }

    private ResponseActions expectCall(ExpectedCount count) {
        return server.expect(count, requestTo(BASE_URL + "/internal/transfers/" + transferId + "/reversal"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Token", SECRET))
                .andExpect(jsonPath("$.initiatorId").value(initiatorId.toString()));
    }

    private ResponseCreator success(HttpStatus status) {
        return withStatus(status).contentType(MediaType.APPLICATION_JSON).body("""
                {"transferId":"%s","fromAccountId":"%s","toAccountId":"%s","fromOwnerId":"%s","toOwnerId":"%s",
                 "amount":123.4500,"fee":1.2300,"currency":"USD",
                 "debit":{"type":"REVERSAL_DEBIT"},"credit":{"type":"REVERSAL_CREDIT"},"somethingNew":true}
                """.formatted(transferId, UUID.randomUUID(), UUID.randomUUID(), initiatorId, UUID.randomUUID()));
    }

    private ResponseCreator error(int status, String code) {
        DefaultResponseCreator creator = withStatus(HttpStatusCode.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"timestamp\":\"2026-12-01T06:00:00Z\",\"status\":%d,\"code\":\"%s\",\"message\":\"%s message\"}"
                        .formatted(status, code, code));
        return status == 503 ? creator.header("Retry-After", "1") : creator;
    }

    @Test
    void createdAndOkAreCompleted_withAmountsAndOwners() {
        expectCall(ExpectedCount.once()).andRespond(success(HttpStatus.CREATED));
        expectCall(ExpectedCount.once()).andRespond(success(HttpStatus.OK));

        for (int i = 0; i < 2; i++) {
            ReversalCallResult result = client.reverse(transferId, initiatorId);

            assertThat(result).isInstanceOf(ReversalCallResult.Completed.class);
            InternalReversalResult body = ((ReversalCallResult.Completed) result).result();
            assertThat(body.transferId()).isEqualTo(transferId);
            assertThat(body.fromOwnerId()).isEqualTo(initiatorId);
            assertThat(body.amount()).isEqualByComparingTo("123.45");
            assertThat(body.fee()).isEqualByComparingTo("1.23");
        }
        server.verify();
    }

    @Test
    void businessRefusals_areRejected_withoutRetry() {
        for (String code : new String[]{"REVERSAL_INSUFFICIENT_FUNDS", "REVERSAL_WINDOW_EXPIRED"}) {
            build(3);
            expectCall(ExpectedCount.once()).andRespond(error(409, code));

            ReversalCallResult result = client.reverse(transferId, initiatorId);

            assertThat(result).isEqualTo(new ReversalCallResult.Rejected(code));
            server.verify();
        }
    }

    @Test
    void serverErrorsAndNetworkFailures_areRetried_thenSucceed() {
        expectCall(ExpectedCount.once()).andRespond(error(503, "RESOURCE_BUSY"));
        expectCall(ExpectedCount.once()).andRespond(withException(new IOException("connection reset")));
        expectCall(ExpectedCount.once()).andRespond(success(HttpStatus.OK));

        assertThat(client.reverse(transferId, initiatorId)).isInstanceOf(ReversalCallResult.Completed.class);
        server.verify();
    }

    @Test
    void attemptsExhausted_isUnavailable() {
        expectCall(ExpectedCount.times(3)).andRespond(error(500, "INTERNAL_ERROR"));

        assertThat(client.reverse(transferId, initiatorId)).isInstanceOf(ReversalCallResult.Unavailable.class);
        server.verify();
    }

    @Test
    void otherAnswers_areUpstreamError_withoutRetry() {
        int[][] statuses = {{401}, {400}, {403}, {404}, {409}};
        String[] codes = {"UNAUTHORIZED", "VALIDATION_FAILED", "FORBIDDEN", "TRANSFER_NOT_FOUND", "TRANSFER_CONFLICT"};
        for (int i = 0; i < statuses.length; i++) {
            build(3);
            expectCall(ExpectedCount.once()).andRespond(error(statuses[i][0], codes[i]));

            assertThat(client.reverse(transferId, initiatorId))
                    .as("HTTP %d %s", statuses[i][0], codes[i])
                    .isInstanceOf(ReversalCallResult.UpstreamError.class);
            server.verify();
        }
    }

    @Test
    void unreadableOrIncompleteSuccessBody_isUpstreamError() {
        expectCall(ExpectedCount.once()).andRespond(
                withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body("{\"amount\":1}"));
        assertThat(client.reverse(transferId, initiatorId)).isInstanceOf(ReversalCallResult.UpstreamError.class);

        build(3);
        expectCall(ExpectedCount.once()).andRespond(
                withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body("not json"));
        assertThat(client.reverse(transferId, initiatorId)).isInstanceOf(ReversalCallResult.UpstreamError.class);
    }

    @Test
    void errorLogDoesNotContainTheSecret() {
        // секрет уходит только заголовком запроса; в деталях результата его нет
        expectCall(ExpectedCount.once()).andRespond(error(401, "UNAUTHORIZED"));

        ReversalCallResult result = client.reverse(transferId, initiatorId);

        assertThat(((ReversalCallResult.UpstreamError) result).detail()).doesNotContain(SECRET);
    }
}
