package io.moneyflow.transfer.config;

import com.fasterxml.jackson.databind.JsonNode;
import io.moneyflow.transfer.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Что видно в описании API; сама страница Swagger UI открывается без токена. */
class OpenApiTest extends IntegrationTestBase {

    private static final String API_ERROR = "#/components/schemas/ApiError";
    private static final String TRANSFER = "#/components/schemas/TransferResponse";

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
    void describesTransferEndpointsWithBearerToken() throws Exception {
        JsonNode docs = apiDocs();

        assertThat(docs.path("info").path("title").asText()).isEqualTo("transfer-service API");
        assertThat(names(docs.path("paths"))).containsExactlyInAnyOrder(
                "/transfers", "/transfers/{id}", "/transfers/{id}/reversal");
        assertThat(docs.path("components").path("securitySchemes").path("bearerAuth").path("scheme").asText())
                .isEqualTo("bearer");
        assertThat(operation(docs, "/transfers", "post").path("security").path(0).has("bearerAuth")).isTrue();
        assertThat(operation(docs, "/transfers/{id}", "get").path("security").path(0).has("bearerAuth")).isTrue();
        assertThat(operation(docs, "/transfers/{id}/reversal", "post").path("security").path(0).has("bearerAuth")).isTrue();
    }

    @Test
    void reversalDocumentsOutcomes() throws Exception {
        JsonNode reversal = operation(apiDocs(), "/transfers/{id}/reversal", "post");

        // пользователь берётся из токена, ключа идемпотентности нет: единственный параметр это id в пути
        assertThat(reversal.path("parameters").size()).isEqualTo(1);
        assertThat(names(reversal.path("responses"))).containsExactlyInAnyOrder(
                "200", "201", "401", "403", "404", "409", "502", "503");
        for (String success : List.of("200", "201")) {
            assertThat(schemaRef(reversal, success)).as(success).isEqualTo(TRANSFER);
        }
        for (String error : List.of("401", "403", "404", "409", "502", "503")) {
            assertThat(schemaRef(reversal, error)).as(error).isEqualTo(API_ERROR);
        }
    }

    /** В коде заголовок необязателен (ради своего кода ошибки), но клиенту он обязателен. */
    @Test
    void createDocumentsRequiredIdempotencyKeyAndOutcomes() throws Exception {
        JsonNode create = operation(apiDocs(), "/transfers", "post");

        assertThat(parameter(create, "Idempotency-Key").path("required").asBoolean()).isTrue();
        // пользователь берётся из токена: параметра jwt в описании быть не должно
        assertThat(create.path("parameters").size()).isEqualTo(1);
        assertThat(names(create.path("responses"))).containsExactlyInAnyOrder(
                "200", "201", "202", "400", "401", "409", "422", "429", "502", "503");
        for (String success : List.of("200", "201", "202")) {
            assertThat(schemaRef(create, success)).as(success).isEqualTo(TRANSFER);
        }
        for (String error : List.of("400", "401", "409", "422", "429", "502", "503")) {
            assertThat(schemaRef(create, error)).as(error).isEqualTo(API_ERROR);
        }
    }

    @Test
    void getDocumentsOwnershipErrors() throws Exception {
        JsonNode read = operation(apiDocs(), "/transfers/{id}", "get");

        assertThat(names(read.path("responses"))).containsExactlyInAnyOrder("200", "401", "403", "404");
        assertThat(schemaRef(read, "200")).isEqualTo(TRANSFER);
        assertThat(schemaRef(read, "404")).isEqualTo(API_ERROR);
    }

    @Test
    void listDocumentsFiltersAndErrors() throws Exception {
        JsonNode list = operation(apiDocs(), "/transfers", "get");

        assertThat(list.path("security").path(0).has("bearerAuth")).isTrue();
        assertThat(names(list.path("responses"))).containsExactlyInAnyOrder("200", "400", "401");
        assertThat(schemaRef(list, "400")).isEqualTo(API_ERROR);
        for (String name : List.of("direction", "status", "from", "to", "page", "size")) {
            assertThat(parameter(list, name).path("in").asText()).as(name).isEqualTo("query");
        }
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
