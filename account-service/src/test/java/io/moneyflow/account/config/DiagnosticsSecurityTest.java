package io.moneyflow.account.config;

import io.moneyflow.account.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Доступ к /internal/diagnostics/** и то, что токен диагностики не может двигать деньги. */
class DiagnosticsSecurityTest extends IntegrationTestBase {

    private static final String DIAGNOSTICS = "/internal/diagnostics/transfers/{id}/ledger";
    private static final String INTERNAL_HEADER = "X-Internal-Token";

    @Autowired
    private DiagnosticsProperties diagnostics;

    private final UUID transferId = UUID.randomUUID();

    @Test
    void diagnosticsTokenOpensGet() throws Exception {
        mockMvc.perform(withDiagnosticsToken(get(DIAGNOSTICS, transferId)))
                .andExpect(status().isOk());
    }

    @Test
    void withoutOrWithWrongTokenIsUnauthorized() throws Exception {
        expectUnauthorized(get(DIAGNOSTICS, transferId));
        expectUnauthorized(get(DIAGNOSTICS, transferId)
                .header(DiagnosticsTokenFilter.HEADER, diagnostics.apiToken() + "x"));
    }

    @Test
    void internalTokenIsUnauthorizedInEitherHeader() throws Exception {
        expectUnauthorized(get(DIAGNOSTICS, transferId).header(INTERNAL_HEADER, internalToken));
        expectUnauthorized(get(DIAGNOSTICS, transferId).header(DiagnosticsTokenFilter.HEADER, internalToken));
    }

    @Test
    void userJwtIsUnauthorized() throws Exception {
        expectUnauthorized(get(DIAGNOSTICS, transferId).header(HttpHeaders.AUTHORIZATION, bearer(newUser())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE", "HEAD"})
    void otherMethodsAreForbiddenEvenWithToken(String method) throws Exception {
        mockMvc.perform(withDiagnosticsToken(request(HttpMethod.valueOf(method), DIAGNOSTICS, transferId)))
                .andExpect(status().isForbidden());
    }

    @Test
    void diagnosticsTokenDoesNotOpenPublicApi() throws Exception {
        UUID account = newAccount("RUB", "10");

        mockMvc.perform(withDiagnosticsToken(get("/accounts/{id}", account)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void diagnosticsTokenCannotCreateTransfer() throws Exception {
        UUID from = newAccount("RUB", "10");
        UUID to = newAccount("RUB", "0");

        for (String headerName : new String[]{DiagnosticsTokenFilter.HEADER, INTERNAL_HEADER}) {
            mockMvc.perform(transfer(UUID.randomUUID(), from, to).header(headerName, diagnostics.apiToken()))
                    .andExpect(status().isUnauthorized());
        }

        assertThat(balanceOf(from)).isEqualByComparingTo("10");
        assertThat(balanceOf(to)).isEqualByComparingTo("0");
    }

    @Test
    void diagnosticsTokenCannotReverseTransfer() throws Exception {
        UUID from = newAccount("RUB", "10");
        UUID to = newAccount("RUB", "0");
        UUID completed = UUID.randomUUID();
        mockMvc.perform(transfer(completed, from, to).header(INTERNAL_HEADER, internalToken))
                .andExpect(status().isCreated());
        String json = objectMapper.writeValueAsString(Map.of("initiatorId", ownerOf(from).toString()));

        for (String headerName : new String[]{DiagnosticsTokenFilter.HEADER, INTERNAL_HEADER}) {
            mockMvc.perform(post("/internal/transfers/{id}/reversal", completed)
                            .header(headerName, diagnostics.apiToken())
                            .contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isUnauthorized());
        }

        assertThat(balanceOf(from)).isEqualByComparingTo("5");
        assertThat(balanceOf(to)).isEqualByComparingTo("5");
    }

    private MockHttpServletRequestBuilder transfer(UUID id, UUID from, UUID to) throws Exception {
        String json = objectMapper.writeValueAsString(Map.of(
                "transferId", id.toString(),
                "initiatorId", ownerOf(from).toString(),
                "fromAccountId", from.toString(),
                "toAccountId", to.toString(),
                "amount", new BigDecimal("5"),
                "currency", "RUB"));
        return post("/internal/transfers").contentType(MediaType.APPLICATION_JSON).content(json);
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
