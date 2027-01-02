package io.moneyflow.account.config;

import com.fasterxml.jackson.databind.JsonNode;
import io.moneyflow.account.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Что видно в описании API и что в него не попадает; сама страница Swagger UI открывается без токена. */
class OpenApiTest extends IntegrationTestBase {

    private static final String API_ERROR = "#/components/schemas/ApiError";

    @Test
    void descriptionAndSwaggerUiAreOpenWithoutToken() throws Exception {
        mockMvc.perform(get("/v3/api-docs.yaml")).andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isOk());
        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string(HttpHeaders.LOCATION, containsString("/swagger-ui/index.html")));
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    @Test
    void describesPublicEndpointsAndNothingInternal() throws Exception {
        JsonNode docs = apiDocs();

        assertThat(docs.path("info").path("title").asText()).isEqualTo("account-service API");
        assertThat(names(docs.path("paths"))).containsExactlyInAnyOrder(
                "/auth/register", "/auth/login", "/auth/refresh", "/auth/logout", "/auth/me", "/accounts", "/accounts/lookup", "/accounts/{id}", "/accounts/{id}/balance",
                "/accounts/{id}/deposits", "/accounts/{id}/transfer-fee", "/accounts/{accountId}/transactions");
    }

    @Test
    void onlyProtectedEndpointsAskForBearerToken() throws Exception {
        JsonNode docs = apiDocs();

        JsonNode scheme = docs.path("components").path("securitySchemes").path("bearerAuth");
        assertThat(scheme.path("scheme").asText()).isEqualTo("bearer");
        assertThat(operation(docs, "/accounts", "get").path("security").path(0).has("bearerAuth")).isTrue();
        assertThat(operation(docs, "/accounts/{accountId}/transactions", "get")
                .path("security").path(0).has("bearerAuth")).isTrue();
        assertThat(operation(docs, "/auth/login", "post").has("security")).isFalse();
        assertThat(operation(docs, "/auth/register", "post").has("security")).isFalse();
        assertThat(operation(docs, "/auth/refresh", "post").has("security")).isFalse();
        assertThat(operation(docs, "/auth/logout", "post").has("security")).isFalse();
        assertThat(operation(docs, "/auth/me", "get").path("security").path(0).has("bearerAuth")).isTrue();
        assertThat(docs.has("security")).isFalse();
    }

    /** Пользователь берётся из токена: параметра jwt в описании быть не должно. */
    @Test
    void authenticatedPrincipalIsNotShownAsParameter() throws Exception {
        JsonNode docs = apiDocs();

        assertThat(operation(docs, "/accounts", "get").has("parameters")).isFalse();
        assertThat(operation(docs, "/accounts", "post").has("parameters")).isFalse();
    }

    @Test
    void depositDocumentsIdempotencyKeyAndOutcomes() throws Exception {
        JsonNode deposit = operation(apiDocs(), "/accounts/{id}/deposits", "post");

        assertThat(parameter(deposit, "Idempotency-Key").path("required").asBoolean()).isTrue();
        assertThat(names(deposit.path("responses"))).containsExactlyInAnyOrder(
                "200", "201", "400", "401", "403", "404", "409", "422", "503");
        assertThat(schemaRef(deposit, "201")).isEqualTo("#/components/schemas/TransactionResponse");
        assertThat(schemaRef(deposit, "200")).isEqualTo("#/components/schemas/TransactionResponse");
        assertThat(schemaRef(deposit, "401")).isEqualTo(API_ERROR);
        assertThat(schemaRef(deposit, "409")).isEqualTo(API_ERROR);
    }

    /** Эндпоинт отвечает 201: ложного 200 рядом быть не должно. */
    @Test
    void createdEndpointsDoNotClaim200() throws Exception {
        JsonNode docs = apiDocs();

        assertThat(names(operation(docs, "/accounts", "post").path("responses")))
                .containsExactlyInAnyOrder("201", "400", "401", "422");
        assertThat(names(operation(docs, "/auth/register", "post").path("responses")))
                .containsExactlyInAnyOrder("201", "400", "409", "429");
    }

    private JsonNode apiDocs() throws Exception {
        byte[] body = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        // байты, а не строка: MockMvc читает ответ без charset как ISO-8859-1 и портит русские описания
        return objectMapper.readTree(body);
    }

    private static JsonNode operation(JsonNode docs, String path, String method) {
        JsonNode operation = docs.path("paths").path(path).path(method);
        assertThat(operation.isMissingNode()).as("%s %s", method, path).isFalse();
        return operation;
    }

    private static List<String> names(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static JsonNode parameter(JsonNode operation, String name) {
        for (JsonNode parameter : operation.path("parameters")) {
            if (parameter.path("name").asText().equals(name)) {
                return parameter;
            }
        }
        throw new AssertionError("Нет параметра " + name + ": " + operation.path("parameters"));
    }

    private static String schemaRef(JsonNode operation, String code) {
        return operation.path("responses").path(code)
                .path("content").path("application/json").path("schema").path("$ref").asText();
    }
}
