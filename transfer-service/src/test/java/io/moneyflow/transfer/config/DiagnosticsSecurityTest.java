package io.moneyflow.transfer.config;

import io.moneyflow.transfer.client.AccountClientProperties;
import io.moneyflow.transfer.support.IntegrationTestBase;
import io.moneyflow.transfer.transfer.Transfer;
import io.moneyflow.transfer.transfer.TransferRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Доступ к /internal/diagnostics/**. Секреты берутся из настроек: их значения может переопределить локальный .env. */
class DiagnosticsSecurityTest extends IntegrationTestBase {

    private static final String DIAGNOSTICS = "/internal/diagnostics/transfers/{id}";

    @Autowired
    private DiagnosticsProperties diagnostics;

    @Autowired
    private AccountClientProperties account;

    @Autowired
    private TransferRepository transfers;

    private final UUID owner = UUID.randomUUID();
    private UUID transferId;

    @BeforeEach
    void saveTransfer() {
        transferId = transfers.saveAndFlush(Transfer.createPending(UUID.randomUUID(), "key-" + UUID.randomUUID(),
                owner, UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10"), "USD", Instant.now())).getId();
    }

    @Test
    void diagnosticsTokenOpensGet() throws Exception {
        mockMvc.perform(withDiagnosticsToken(get(DIAGNOSTICS, transferId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(transferId.toString()));
    }

    @Test
    void withoutTokenIsUnauthorized() throws Exception {
        expectUnauthorized(get(DIAGNOSTICS, transferId));
    }

    @Test
    void wrongTokenIsUnauthorized() throws Exception {
        expectUnauthorized(get(DIAGNOSTICS, transferId)
                .header(DiagnosticsTokenFilter.HEADER, diagnostics.apiToken() + "x"));
    }

    @Test
    void internalTokenIsUnauthorizedInEitherHeader() throws Exception {
        expectUnauthorized(get(DIAGNOSTICS, transferId)
                .header(DiagnosticsTokenFilter.HEADER, account.internalToken()));
        expectUnauthorized(get(DIAGNOSTICS, transferId)
                .header("X-Internal-Token", account.internalToken()));
    }

    @Test
    void userJwtIsUnauthorizedEvenForOwner() throws Exception {
        expectUnauthorized(get(DIAGNOSTICS, transferId).header(HttpHeaders.AUTHORIZATION, bearer(owner)));
    }

    @Test
    void unknownPathWithoutTokenIsUnauthorized() throws Exception {
        expectUnauthorized(get("/internal/diagnostics/no-such-path"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE", "HEAD"})
    void otherMethodsAreForbiddenEvenWithToken(String method) throws Exception {
        mockMvc.perform(withDiagnosticsToken(request(HttpMethod.valueOf(method), DIAGNOSTICS, transferId)))
                .andExpect(status().isForbidden());
    }

    @Test
    void postWithoutTokenIsUnauthorized() throws Exception {
        expectUnauthorized(post(DIAGNOSTICS, transferId));
    }

    @Test
    void diagnosticsTokenDoesNotOpenPublicApi() throws Exception {
        mockMvc.perform(withDiagnosticsToken(get("/transfers/{id}", transferId)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(withDiagnosticsToken(post("/transfers/{id}/reversal", transferId)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(withDiagnosticsToken(post("/transfers")
                        .contentType(MediaType.APPLICATION_JSON).content("{}")))
                .andExpect(status().isUnauthorized());
    }

    private MockHttpServletRequestBuilder withDiagnosticsToken(MockHttpServletRequestBuilder builder) {
        return builder.header(DiagnosticsTokenFilter.HEADER, diagnostics.apiToken());
    }

    private void expectUnauthorized(MockHttpServletRequestBuilder builder) throws Exception {
        mockMvc.perform(builder)
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }
}
