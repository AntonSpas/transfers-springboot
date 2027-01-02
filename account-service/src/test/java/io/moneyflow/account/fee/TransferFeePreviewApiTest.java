package io.moneyflow.account.fee;

import io.moneyflow.account.account.CurrencyRepository;
import io.moneyflow.account.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** В общем контексте ставка 0; ненулевая комиссия проверяется на сервисе с собственным калькулятором. */
class TransferFeePreviewApiTest extends IntegrationTestBase {

    @Autowired
    CurrencyRepository currencies;

    private ResultActions preview(String authorization, UUID account, String amount) throws Exception {
        return mockMvc.perform(get("/accounts/{id}/transfer-fee", account)
                .param("amount", amount)
                .header(HttpHeaders.AUTHORIZATION, authorization));
    }

    private TransferFeeQueryService serviceWithOnePercent() {
        FeeProperties properties = new FeeProperties(
                new FeeProperties.Transfer(BigDecimal.ONE, Map.of("RUB", BigDecimal.ONE)));
        return new TransferFeeQueryService(accountService, currencies, new TransferFeeCalculator(properties));
    }

    @Test
    void returnsAmountFeeAndTotalWithoutCheckingOrChangingBalance() throws Exception {
        UUID account = newAccount("RUB", "0");

        var json = body(preview(ownerBearer(account), account, "100.50").andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("RUB")));

        assertThat(decimal(json.get("amount"))).isEqualByComparingTo("100.50");
        assertThat(decimal(json.get("fee"))).isEqualByComparingTo("0");
        assertThat(decimal(json.get("total"))).isEqualByComparingTo("100.50");
        assertThat(balanceOf(account)).isEqualByComparingTo("0");
    }

    @Test
    void appliesPercentAndMinimumOfTheAccountCurrency() {
        UUID account = newAccount("RUB", "0");
        TransferFeeQueryService service = serviceWithOnePercent();

        TransferFeeResponse large = service.preview(account, ownerOf(account), new BigDecimal("1000"));
        TransferFeeResponse small = service.preview(account, ownerOf(account), new BigDecimal("10"));

        assertThat(large.fee()).isEqualByComparingTo("10");
        assertThat(large.total()).isEqualByComparingTo("1010");
        assertThat(small.fee()).isEqualByComparingTo("1");
        assertThat(small.total()).isEqualByComparingTo("11");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "-5", "1000000000000000", "1e2147483647"})
    void rejectsAmountOutOfRange(String amount) throws Exception {
        UUID account = newAccount("RUB", "0");

        preview(ownerBearer(account), account, amount)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void rejectsTextAsAmount() throws Exception {
        UUID account = newAccount("RUB", "0");

        preview(ownerBearer(account), account, "abc")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void rejectsTooPreciseAmount() throws Exception {
        UUID account = newAccount("RUB", "0");

        preview(ownerBearer(account), account, "1.005")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT_PRECISION"));
    }

    @Test
    void onlyTheOwnerMayAsk() throws Exception {
        UUID account = newAccount("RUB", "0");

        preview(bearer(newUser()), account, "10")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        preview(bearer(newUser()), UUID.randomUUID(), "10")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_FOUND"));
        mockMvc.perform(get("/accounts/{id}/transfer-fee", account).param("amount", "10"))
                .andExpect(status().isUnauthorized());
    }
}
