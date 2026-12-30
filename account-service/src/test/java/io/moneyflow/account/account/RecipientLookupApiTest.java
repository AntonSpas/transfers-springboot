package io.moneyflow.account.account;

import io.moneyflow.account.auth.User;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.moneyflow.account.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /accounts/lookup}: доступ, состав ответа и главное свойство приватности: «нет такой почты» и «нет счёта
 * в этой валюте» неотличимы по ответу. Ограничение частоты в общем контексте выключено, его проверяет
 * {@code RecipientLookupRateLimitTest}.
 */
class RecipientLookupApiTest extends IntegrationTestBase {

    private final UUID caller = UUID.randomUUID();

    private String emailOf(UUID userId) {
        return users.findById(userId).orElseThrow().getEmail();
    }

    private ResultActions lookup(String email, String currency) throws Exception {
        var request = get("/accounts/lookup").header(HttpHeaders.AUTHORIZATION, bearer(caller));
        if (email != null) {
            request.param("email", email);
        }
        if (currency != null) {
            request.param("currency", currency);
        }
        return mockMvc.perform(request);
    }

    /** Ответ без поля {@code timestamp}: остальное должно совпадать байт в байт. */
    private static String stable(MockHttpServletResponse response) throws Exception {
        ObjectNode node = (ObjectNode) new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(response.getContentAsString());
        node.remove("timestamp");
        return response.getStatus() + " " + response.getContentType() + " " + node;
    }

    // ---------- доступ ----------

    @Test
    void withoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/accounts/lookup").param("email", "a@b.c").param("currency", "USD"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void expiredTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/accounts/lookup").param("email", "a@b.c").param("currency", "USD")
                        .header(HttpHeaders.AUTHORIZATION, expiredBearer(caller)))
                .andExpect(status().isUnauthorized());
    }

    // ---------- успех и состав ответа ----------

    @Test
    void foundAccountReturnsOnlyIdCurrencyAndName() throws Exception {
        UUID owner = newUser();
        UUID account = newAccount(owner, "USD", "123.45");

        MockHttpServletResponse response = lookup(emailOf(owner), "USD")
                .andExpect(status().isOk()).andReturn().getResponse();
        JsonNode body = objectMapper.readTree(response.getContentAsString());

        List<String> fields = new ArrayList<>();
        body.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("accountId", "currency", "recipientName");
        assertThat(body.get("recipientName").isNull()).isTrue(); // у пользователя без имени
        assertThat(body.get("accountId").asText()).isEqualTo(account.toString());
        assertThat(body.get("currency").asText()).isEqualTo("USD");
        assertThat(response.getContentAsString()).doesNotContain("123.45", "balance", "ownerId", emailOf(owner),
                owner.toString());
        assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
    }

    @Test
    void emailIsMatchedIgnoringCaseAndSurroundingSpaces() throws Exception {
        UUID owner = newUser();
        UUID account = newAccount(owner, "EUR", "0");

        lookup("  " + emailOf(owner).toUpperCase() + " ", "EUR")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(account.toString()));
    }

    @Test
    void currencyChoosesTheAccountAndUsersDoNotMix() throws Exception {
        UUID owner = newUser();
        UUID usd = newAccount(owner, "USD", "0");
        UUID eur = newAccount(owner, "EUR", "0");
        UUID otherUsd = newAccount("USD", "0");

        lookup(emailOf(owner), "EUR").andExpect(jsonPath("$.accountId").value(eur.toString()));
        lookup(emailOf(owner), "USD").andExpect(jsonPath("$.accountId").value(usd.toString()));
        lookup(emailOf(ownerOf(otherUsd)), "USD").andExpect(jsonPath("$.accountId").value(otherUsd.toString()));
    }

    @Test
    void severalAccountsInOneCurrencyGiveTheOldestOne() throws Exception {
        UUID owner = newUser();
        UUID newer = newAccount(owner, "USD", "0");
        UUID older = newAccount(owner, "USD", "0");
        jdbc.update("update accounts set created_at = ? where id = ?",
                java.sql.Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")), older);
        jdbc.update("update accounts set created_at = ? where id = ?",
                java.sql.Timestamp.from(Instant.parse("2026-06-01T00:00:00Z")), newer);

        lookup(emailOf(owner), "USD").andExpect(jsonPath("$.accountId").value(older.toString()));
    }

    @Test
    void callerMayFindOwnAccount() throws Exception {
        UUID self = newUser();
        UUID account = newAccount(self, "USD", "0");

        mockMvc.perform(get("/accounts/lookup").param("email", emailOf(self)).param("currency", "USD")
                        .header(HttpHeaders.AUTHORIZATION, bearer(self)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(account.toString()));
    }

    // ---------- приватность: неотличимость отказов ----------

    @Test
    void unknownEmailAndMissingCurrencyAreIndistinguishable() throws Exception {
        UUID owner = newUser();
        newAccount(owner, "USD", "0");

        MockHttpServletResponse noUser = lookup("nobody-" + UUID.randomUUID() + "@test.local", "USD")
                .andExpect(status().isNotFound()).andReturn().getResponse();
        MockHttpServletResponse noAccount = lookup(emailOf(owner), "EUR")
                .andExpect(status().isNotFound()).andReturn().getResponse();
        MockHttpServletResponse userWithoutAnyAccount = lookup(emailOf(newUser()), "USD")
                .andExpect(status().isNotFound()).andReturn().getResponse();

        assertThat(stable(noUser)).isEqualTo(stable(noAccount)).isEqualTo(stable(userWithoutAnyAccount));
        assertThat(stable(noUser)).contains("RECIPIENT_NOT_FOUND");
        assertThat(noUser.getHeaderNames()).containsExactlyInAnyOrderElementsOf(noAccount.getHeaderNames());
    }

    @Test
    void wellFormedButUnsupportedCurrencyLooksLikeAnyOtherMiss() throws Exception {
        UUID owner = newUser();
        newAccount(owner, "USD", "0");

        MockHttpServletResponse unsupported = lookup(emailOf(owner), "XXX")
                .andExpect(status().isNotFound()).andReturn().getResponse();
        MockHttpServletResponse unknownUser = lookup("nobody-" + UUID.randomUUID() + "@test.local", "USD")
                .andExpect(status().isNotFound()).andReturn().getResponse();

        assertThat(stable(unsupported)).isEqualTo(stable(unknownUser));
    }

    @Test
    void invalidParametersAreRejectedTheSameWhetherOrNotTheUserExists() throws Exception {
        UUID owner = newUser();
        newAccount(owner, "USD", "0");

        for (String currency : new String[]{"usd", "US", "USDX", "12A", ""}) {
            MockHttpServletResponse known = lookup(emailOf(owner), currency)
                    .andExpect(status().isBadRequest()).andReturn().getResponse();
            MockHttpServletResponse unknown = lookup("nobody@test.local", currency)
                    .andExpect(status().isBadRequest()).andReturn().getResponse();
            assertThat(stable(known)).isEqualTo(stable(unknown));
        }
    }

    // ---------- проверка параметров ----------

    @Test
    void missingOrMalformedParametersAreBadRequests() throws Exception {
        lookup(null, "USD").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        lookup("a@b.c", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        lookup("", "USD").andExpect(status().isBadRequest());
        lookup("   ", "USD").andExpect(status().isBadRequest());
        lookup("not-an-email", "USD").andExpect(status().isBadRequest());
        lookup("two words@test.local", "USD").andExpect(status().isBadRequest());
        lookup("a".repeat(250) + "@test.local", "USD").andExpect(status().isBadRequest());
    }

    @Test
    void usersEmailIsNotLeakedInTheNotFoundBody() throws Exception {
        String email = "probe-" + UUID.randomUUID() + "@test.local";

        String body = lookup(email, "USD").andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(email);
    }

    @Test
    void namedOwnerIsShownWithoutTheFullSurname() throws Exception {
        String email = "named-" + UUID.randomUUID() + "@example.com";
        UUID owner = users.saveAndFlush(new User(email, "not-a-real-hash", "Анна", "Петрова")).getId();
        newAccount(owner, "USD", "0");

        MockHttpServletResponse response = lookup(email, "USD")
                .andExpect(status().isOk()).andReturn().getResponse();
        JsonNode body = objectMapper.readTree(response.getContentAsByteArray());

        assertThat(body.get("recipientName").asText()).isEqualTo("Анна П.");
        assertThat(body.toString()).doesNotContain("Петрова");
    }
}
