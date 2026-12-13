package io.moneyflow.account.ledger;

import io.micrometer.core.instrument.MeterRegistry;
import io.moneyflow.account.account.CurrencyRepository;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.cache.BalanceCache;
import io.moneyflow.account.fee.FeeProperties;
import io.moneyflow.account.fee.TransferFeeCalculator;
import io.moneyflow.account.support.IntegrationTestBase;
import io.moneyflow.account.transaction.AccountTransactionRepository;
import io.moneyflow.account.transfer.TransferReversalService;
import io.moneyflow.account.transfer.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/**
 * Счётчики {@code ledger.fees} и {@code ledger.reversals}: считаются только реально закоммиченные комиссии и
 * возвраты, повтор и откат счётчики не трогают. Счётчики общие на контекст, поэтому тесты сравнивают значения
 * до и после операции.
 */
class LedgerMetricsTest extends IntegrationTestBase {

    @Autowired
    AccountTransactionRepository transactions;
    @Autowired
    AuditService audit;
    @Autowired
    CurrencyRepository currencies;
    @Autowired
    LedgerService ledger;
    @Autowired
    BalanceCache balanceCache;
    @Autowired
    TransferReversalService reversals;
    @Autowired
    PlatformTransactionManager txManager;
    @Autowired
    MeterRegistry meters;

    private TransferService service(String percent) {
        FeeProperties properties = new FeeProperties(new FeeProperties.Transfer(new BigDecimal(percent), Map.of()));
        return new TransferService(accounts, transactions, audit, currencies, ledger, balanceCache,
                new TransferFeeCalculator(properties));
    }

    private void transfer(TransferService service, UUID transferId, UUID from, UUID to, String amount) {
        new TransactionTemplate(txManager).executeWithoutResult(status ->
                service.transfer(transferId, ownerOf(from), from, to, new BigDecimal(amount), "RUB"));
    }

    private double counter(String name) {
        return meters.get(name).counter().count();
    }

    @Test
    void feeAndReversal_areCountedOnce_andReplayDoesNotCount() {
        double feesBefore = counter(LedgerService.FEES_METRIC);
        double reversalsBefore = counter(LedgerService.REVERSALS_METRIC);
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        TransferService withFee = service("1");

        transfer(withFee, transferId, from, to, "100.00");
        assertThat(counter(LedgerService.FEES_METRIC)).isEqualTo(feesBefore + 1);
        assertThat(counter(LedgerService.REVERSALS_METRIC)).isEqualTo(reversalsBefore);

        // повтор перевода и повтор возврата денег не двигают и счётчики не увеличивают
        transfer(withFee, transferId, from, to, "100.00");
        assertThat(counter(LedgerService.FEES_METRIC)).isEqualTo(feesBefore + 1);

        reversals.reverse(transferId, ownerOf(from));
        assertThat(counter(LedgerService.REVERSALS_METRIC)).isEqualTo(reversalsBefore + 1);
        assertThat(counter(LedgerService.FEES_METRIC)).isEqualTo(feesBefore + 1);

        reversals.reverse(transferId, ownerOf(from));
        assertThat(counter(LedgerService.REVERSALS_METRIC)).isEqualTo(reversalsBefore + 1);
    }

    @Test
    void transferWithoutFee_isNotCounted() {
        double feesBefore = counter(LedgerService.FEES_METRIC);
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");

        transfer(service("0"), UUID.randomUUID(), from, to, "40.00");

        assertThat(counter(LedgerService.FEES_METRIC)).isEqualTo(feesBefore);
    }

    @Test
    void rolledBackFeeTransfer_isNotCounted() {
        double feesBefore = counter(LedgerService.FEES_METRIC);
        AuditService failingAudit = mock(AuditService.class);
        doThrow(new IllegalStateException("boom")).when(failingAudit)
                .record(any(), any(), any(), any(), any());
        TransferService service = new TransferService(accounts, transactions, failingAudit, currencies, ledger,
                balanceCache, new TransferFeeCalculator(new FeeProperties(
                        new FeeProperties.Transfer(new BigDecimal("1"), Map.of()))));
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");

        assertThatThrownBy(() -> transfer(service, UUID.randomUUID(), from, to, "100.00"))
                .isInstanceOf(IllegalStateException.class).hasMessage("boom");

        assertThat(counter(LedgerService.FEES_METRIC)).isEqualTo(feesBefore);
    }
}
