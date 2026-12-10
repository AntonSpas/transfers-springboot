package io.moneyflow.account.transfer;

import io.moneyflow.account.account.CurrencyRepository;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.cache.BalanceCache;
import io.moneyflow.account.fee.FeeProperties;
import io.moneyflow.account.fee.TransferFeeCalculator;
import io.moneyflow.account.ledger.LedgerService;
import io.moneyflow.account.support.IntegrationTestBase;
import io.moneyflow.account.transaction.AccountTransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/**
 * Перевод с комиссией: списание {@code amount + fee}, зачисление {@code amount}, запись {@code FEES} в ledger.
 * <p>
 * Общий контекст тестов работает с нулевой ставкой, поэтому {@link TransferService} собирается здесь вручную
 * с нужной ставкой поверх тех же репозиториев, ledger и базы; транзакцию, которую в приложении даёт
 * {@code @Transactional}, открывает {@link TransactionTemplate}.
 */
class TransferFeeTest extends IntegrationTestBase {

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
    PlatformTransactionManager txManager;

    private TransferService service(String percent, Map<String, BigDecimal> minimum, LedgerService ledgerService) {
        FeeProperties properties = new FeeProperties(new FeeProperties.Transfer(new BigDecimal(percent), minimum));
        return new TransferService(accounts, transactions, audit, currencies, ledgerService, balanceCache,
                new TransferFeeCalculator(properties));
    }

    private TransferService service(String percent) {
        return service(percent, Map.of(), ledger);
    }

    private TransferOutcome transfer(TransferService service, UUID transferId, UUID from, UUID to, String amount) {
        return new TransactionTemplate(txManager).execute(status ->
                service.transfer(transferId, ownerOf(from), from, to, new BigDecimal(amount), "RUB"));
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private int journalEntries(UUID transferId) {
        return count("select count(*) from ledger_entries e join ledger_journals j on j.id = e.journal_id "
                + "where j.transfer_id = ?", transferId);
    }

    private BigDecimal feesEntry(UUID transferId) {
        List<BigDecimal> rows = jdbc.queryForList(
                "select e.amount from ledger_entries e join ledger_journals j on j.id = e.journal_id "
                        + "where j.transfer_id = ? and e.system_account = 'FEES' and e.direction = 'CREDIT'",
                BigDecimal.class, transferId);
        assertThat(rows).hasSizeLessThanOrEqualTo(1);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Баланс по ledger: Σ CREDIT − Σ DEBIT. */
    private BigDecimal ledgerBalance(UUID accountId) {
        return jdbc.queryForObject(
                "select coalesce(sum(case direction when 'CREDIT' then amount else -amount end), 0) "
                        + "from ledger_entries where account_id = ?", BigDecimal.class, accountId);
    }

    @Test
    void feeIsChargedOnTopOfAmount_andPostedToFees() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();

        // 1% от 123,45 = 1,2345 → 1,23
        TransferOutcome outcome = transfer(service("1"), transferId, from, to, "123.45");

        assertThat(outcome.replayed()).isFalse();
        assertThat(outcome.result().amount()).isEqualByComparingTo("123.45");
        assertThat(outcome.result().fee()).isEqualByComparingTo("1.23");
        assertThat(outcome.result().debit().getAmount()).isEqualByComparingTo("124.68");
        assertThat(outcome.result().debit().getBalanceAfter()).isEqualByComparingTo("875.32");
        assertThat(outcome.result().credit().getAmount()).isEqualByComparingTo("123.45");
        assertThat(balanceOf(from)).isEqualByComparingTo("875.32");
        assertThat(balanceOf(to)).isEqualByComparingTo("123.45");

        assertThat(journalEntries(transferId)).isEqualTo(3);
        assertThat(feesEntry(transferId)).isEqualByComparingTo("1.23");
        assertThat(count("select count(*) from ledger_entries e join ledger_journals j on j.id = e.journal_id "
                + "where j.transfer_id = ? and e.system_account = 'FEES' and e.account_transaction_id is null",
                transferId)).isEqualTo(1);
        // ledger и материализованный баланс сходятся
        assertThat(ledgerBalance(from)).isEqualByComparingTo(balanceOf(from));
        assertThat(ledgerBalance(to)).isEqualByComparingTo(balanceOf(to));
        // журнал сбалансирован: DEBIT = CREDIT
        assertThat(jdbc.queryForObject(
                "select sum(case e.direction when 'CREDIT' then e.amount else -e.amount end) from ledger_entries e "
                        + "join ledger_journals j on j.id = e.journal_id where j.transfer_id = ?",
                BigDecimal.class, transferId)).isEqualByComparingTo("0");
    }

    @Test
    void zeroRate_chargesNothing_andWritesNoSystemEntry() {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();

        TransferOutcome outcome = transfer(service("0"), transferId, from, to, "40.00");

        assertThat(outcome.result().fee()).isEqualByComparingTo("0");
        assertThat(outcome.result().debit().getAmount()).isEqualByComparingTo("40.00");
        assertThat(balanceOf(from)).isEqualByComparingTo("60.00");
        assertThat(balanceOf(to)).isEqualByComparingTo("40.00");
        assertThat(journalEntries(transferId)).isEqualTo(2);
        assertThat(feesEntry(transferId)).isNull();
    }

    @Test
    void feeRoundedToZero_isNotPosted() {
        UUID from = newAccount("RUB", "10");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();

        // 1% от 0,49 = 0,0049 → 0,00
        TransferOutcome outcome = transfer(service("1"), transferId, from, to, "0.49");

        assertThat(outcome.result().fee()).isEqualByComparingTo("0");
        assertThat(balanceOf(from)).isEqualByComparingTo("9.51");
        assertThat(journalEntries(transferId)).isEqualTo(2);
        assertThat(feesEntry(transferId)).isNull();
    }

    @Test
    void minimumFee_raisesSmallFee() {
        UUID from = newAccount("RUB", "10");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        TransferService service = service("1", Map.of("RUB", new BigDecimal("0.50")), ledger);

        // 1% от 1,00 = 0,01, минимум 0,50
        TransferOutcome outcome = transfer(service, transferId, from, to, "1.00");

        assertThat(outcome.result().fee()).isEqualByComparingTo("0.50");
        assertThat(balanceOf(from)).isEqualByComparingTo("8.50");
        assertThat(balanceOf(to)).isEqualByComparingTo("1.00");
        assertThat(feesEntry(transferId)).isEqualByComparingTo("0.50");
    }

    @Test
    void insufficientBecauseOfFee_movesNothing() {
        UUID from = newAccount("RUB", "100.00");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();

        // сумма влезает в баланс, сумма с комиссией (101,00) нет
        assertThatThrownBy(() -> transfer(service("1"), transferId, from, to, "100.00"))
                .isInstanceOf(InsufficientFundsException.class);

        assertThat(balanceOf(from)).isEqualByComparingTo("100.00");
        assertThat(balanceOf(to)).isEqualByComparingTo("0");
        assertThat(count("select count(*) from account_transactions where transfer_id = ?", transferId)).isZero();
        assertThat(count("select count(*) from ledger_journals where transfer_id = ?", transferId)).isZero();
    }

    @Test
    void balanceEqualToAmountPlusFee_isEnough() {
        UUID from = newAccount("RUB", "101.00");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();

        TransferOutcome outcome = transfer(service("1"), transferId, from, to, "100.00");

        assertThat(outcome.result().fee()).isEqualByComparingTo("1.00");
        assertThat(balanceOf(from)).isEqualByComparingTo("0");
        assertThat(balanceOf(to)).isEqualByComparingTo("100.00");
        assertThat(feesEntry(transferId)).isEqualByComparingTo("1.00");
    }

    @Test
    void failureAfterMoneyMoved_rollsBackEverything() {
        UUID from = newAccount("RUB", "500");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        LedgerService failing = mock(LedgerService.class);
        doThrow(new IllegalStateException("boom"))
                .when(failing).recordTransfer(any(), any(), any(), any(), any(), any(), any(), any());

        assertThatThrownBy(() -> transfer(service("1", Map.of(), failing), transferId, from, to, "100.00"))
                .isInstanceOf(IllegalStateException.class).hasMessage("boom");

        assertThat(balanceOf(from)).isEqualByComparingTo("500");
        assertThat(balanceOf(to)).isEqualByComparingTo("0");
        assertThat(count("select count(*) from account_transactions where transfer_id = ?", transferId)).isZero();
        assertThat(count("select count(*) from ledger_journals where transfer_id = ?", transferId)).isZero();
        assertThat(countAudit("TRANSFER", transferId)).isZero();
    }

    @Test
    void replay_returnsStoredResult_evenIfRateChanged() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        TransferOutcome first = transfer(service("1"), transferId, from, to, "123.45");

        // повтор после смены ставки (и с отключённой комиссией) возвращает прежнюю комиссию и ничего не двигает
        TransferOutcome again = transfer(service("5"), transferId, from, to, "123.45");
        TransferOutcome withoutFee = transfer(service("0"), transferId, from, to, "123.45");

        assertThat(again.replayed()).isTrue();
        assertThat(withoutFee.replayed()).isTrue();
        assertThat(again.result().fee()).isEqualByComparingTo("1.23");
        assertThat(withoutFee.result().fee()).isEqualByComparingTo("1.23");
        assertThat(again.result().amount()).isEqualByComparingTo("123.45");
        assertThat(again.result().debit().getId()).isEqualTo(first.result().debit().getId());
        assertThat(balanceOf(from)).isEqualByComparingTo("875.32");
        assertThat(balanceOf(to)).isEqualByComparingTo("123.45");
        assertThat(count("select count(*) from ledger_journals where transfer_id = ?", transferId)).isEqualTo(1);
        assertThat(journalEntries(transferId)).isEqualTo(3);
        assertThat(countAudit("TRANSFER", transferId)).isEqualTo(1);
    }

    @Test
    void replay_withDifferentAmount_isConflict_andFeeIsNotConfusedWithAmount() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        transfer(service("1"), transferId, from, to, "100.00");

        // списание было 101,00: повтор с суммой 101,00 не должен быть принят за тот же перевод
        assertThatThrownBy(() -> transfer(service("1"), transferId, from, to, "101.00"))
                .isInstanceOf(TransferConflictException.class);
        assertThatThrownBy(() -> transfer(service("1"), transferId, from, to, "99.00"))
                .isInstanceOf(TransferConflictException.class);

        assertThat(balanceOf(from)).isEqualByComparingTo("899.00");
        assertThat(balanceOf(to)).isEqualByComparingTo("100.00");
    }
}
