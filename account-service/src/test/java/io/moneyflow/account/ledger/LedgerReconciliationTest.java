package io.moneyflow.account.ledger;

import io.micrometer.core.instrument.MeterRegistry;
import io.moneyflow.account.account.CurrencyRepository;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.cache.BalanceCache;
import io.moneyflow.account.fee.FeeProperties;
import io.moneyflow.account.fee.TransferFeeCalculator;
import io.moneyflow.account.ledger.LedgerReconciliation.Check;
import io.moneyflow.account.ledger.LedgerReconciliation.Result;
import io.moneyflow.account.support.IntegrationTestBase;
import io.moneyflow.account.transaction.AccountTransactionRepository;
import io.moneyflow.account.transfer.TransferReversalService;
import io.moneyflow.account.transfer.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Сверка в общей базе тестов. Часть тестов создаёт данные в обход сервисов (и таблицы только для добавления
 * не очистить), поэтому глобальный ноль здесь не проверяется: тесты ищут свои счета, проводки и журналы
 * среди найденного, а намеренные поломки делают внутри транзакции, которая откатывается.
 * Глобальный ноль и ERROR в логе проверяет {@link LedgerReconciliationDatabaseTest} на отдельных базах.
 */
class LedgerReconciliationTest extends IntegrationTestBase {

    /** Больше любого числа чужих расхождений в общей базе: свои строки не потеряются за пределом выборки. */
    private static final int LIMIT = 100_000;

    @Autowired
    LedgerReconciliation reconciliation;
    @Autowired
    TransferService transferService;
    @Autowired
    TransferReversalService reversals;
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
    @Autowired
    MeterRegistry registry;

    /** Выполняет тело в транзакции, которая всегда откатывается; сверка внутри неё видит несохранённые строки. */
    private <T> T inRolledBackTransaction(Supplier<T> body) {
        return new TransactionTemplate(txManager).execute(status -> {
            try {
                return body.get();
            } finally {
                status.setRollbackOnly();
            }
        });
    }

    @Test
    void accountsCreatedThroughServices_areNotReported() {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "5");
        UUID transferId = UUID.randomUUID();
        transferService.transfer(transferId, ownerOf(from), from, to, new BigDecimal("30.5"), "RUB");
        List<UUID> transactions = jdbc.queryForList(
                "select id from account_transactions where account_id in (?, ?)", UUID.class, from, to);
        List<UUID> journals = jdbc.queryForList(
                "select distinct journal_id from ledger_entries where account_id in (?, ?)", UUID.class, from, to);

        Result result = reconciliation.inspect(LIMIT);

        assertThat(result.of(Check.BALANCE).sample()).doesNotContain(from, to);
        assertThat(result.of(Check.MISSING_ENTRY).sample()).doesNotContainAnyElementsOf(transactions);
        assertThat(result.of(Check.UNBALANCED_JOURNAL).sample()).doesNotContainAnyElementsOf(journals);
        assertThat(transactions).hasSize(4);   // два пополнения, списание и зачисление
        assertThat(journals).hasSize(3);
    }

    @Test
    void reversalWithFee_createdThroughServices_isNotReported() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        FeeProperties properties = new FeeProperties(new FeeProperties.Transfer(new BigDecimal("1"), Map.of()));
        TransferService withFee = new TransferService(accounts, transactions, audit, currencies, ledger, balanceCache,
                new TransferFeeCalculator(properties));
        new TransactionTemplate(txManager).executeWithoutResult(status ->
                withFee.transfer(transferId, ownerOf(from), from, to, new BigDecimal("100.00"), "RUB"));

        reversals.reverse(transferId, ownerOf(from));

        UUID reversalJournal = jdbc.queryForObject("select r.id from ledger_journals r "
                + "join ledger_journals o on o.id = r.reverses_journal_id where o.transfer_id = ?", UUID.class, transferId);
        assertThat(jdbc.queryForObject("select count(*) from ledger_entries where journal_id = ?", Integer.class,
                reversalJournal)).isEqualTo(3);

        Result result = reconciliation.inspect(LIMIT);

        assertThat(result.of(Check.REVERSAL).sample()).doesNotContain(reversalJournal);
        assertThat(result.of(Check.UNBALANCED_JOURNAL).sample()).doesNotContain(reversalJournal);
    }

    @Test
    void corruptedBalance_isFound() {
        UUID account = newAccount("RUB", "10");
        UUID other = newAccount("RUB", "10");

        Result result = inRolledBackTransaction(() -> {
            jdbc.update("update accounts set balance = balance + 1 where id = ?", account);
            return reconciliation.inspect(LIMIT);
        });

        assertThat(result.of(Check.BALANCE).sample()).contains(account).doesNotContain(other);
        assertThat(result.of(Check.BALANCE).count()).isPositive();
        // откат вернул данные: поломка не осталась в базе
        assertThat(balanceOf(account)).isEqualByComparingTo("10");
        assertThat(reconciliation.inspect(LIMIT).of(Check.BALANCE).sample()).doesNotContain(account);
    }

    @Test
    void transactionWithoutLedgerEntry_isFound() {
        UUID account = newAccount("RUB", "0");
        UUID txId = UUID.randomUUID();

        Result result = inRolledBackTransaction(() -> {
            jdbc.update("insert into account_transactions (id, account_id, type, amount, balance_after, idempotency_key) "
                    + "values (?, ?, 'DEPOSIT', 1, 1, ?)", txId, account, "k-" + UUID.randomUUID());
            return reconciliation.inspect(LIMIT);
        });

        assertThat(result.of(Check.MISSING_ENTRY).sample()).contains(txId);
        assertThat(reconciliation.inspect(LIMIT).of(Check.MISSING_ENTRY).sample()).doesNotContain(txId);
    }

    @Test
    void unbalancedAndEmptyJournals_areFound() {
        UUID account = newAccount("RUB", "0");
        UUID unbalanced = UUID.randomUUID();
        UUID empty = UUID.randomUUID();

        // Отложенные триггеры БД сработали бы только на commit, которого здесь не будет.
        Result result = inRolledBackTransaction(() -> {
            jdbc.update("insert into ledger_journals (id, kind, created_at) values (?, 'DEPOSIT', now())", unbalanced);
            jdbc.update("insert into ledger_entries (id, journal_id, system_account, currency, direction, amount, created_at) "
                    + "values (?, ?, 'EXTERNAL_FUNDING', 'RUB', 'DEBIT', 10, now())", UUID.randomUUID(), unbalanced);
            jdbc.update("insert into ledger_entries (id, journal_id, account_id, currency, direction, amount, created_at) "
                    + "values (?, ?, ?, 'RUB', 'CREDIT', 9, now())", UUID.randomUUID(), unbalanced, account);
            jdbc.update("insert into ledger_journals (id, kind, created_at) values (?, 'DEPOSIT', now())", empty);
            return reconciliation.inspect(LIMIT);
        });

        assertThat(result.of(Check.UNBALANCED_JOURNAL).sample()).contains(unbalanced, empty);
        assertThat(reconciliation.inspect(LIMIT).of(Check.UNBALANCED_JOURNAL).sample())
                .doesNotContain(unbalanced, empty);
    }

    @Test
    void sampleIsLimitedButCountIsNot() {
        Result result = inRolledBackTransaction(() -> {
            UUID a = newAccount("RUB", "1");
            UUID b = newAccount("RUB", "1");
            jdbc.update("update accounts set balance = balance + 1 where id in (?, ?)", a, b);
            return reconciliation.inspect(1);
        });

        assertThat(result.of(Check.BALANCE).sample()).hasSize(1);
        assertThat(result.of(Check.BALANCE).count()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void runOnce_publishesMetrics() {
        double runsBefore = registry.get("ledger.reconciliation.runs").tag("result", "success").counter().count();
        double started = System.currentTimeMillis() / 1000.0;

        Result result = reconciliation.runOnce();

        for (Check check : Check.values()) {
            assertThat(registry.get("ledger.reconciliation.mismatches").tag("check", check.tag).gauge().value())
                    .isEqualTo((double) result.of(check).count());
            assertThat(registry.get("ledger.reconciliation.duration").tag("check", check.tag).timer().count())
                    .isPositive();
        }
        assertThat(registry.get("ledger.reconciliation.runs").tag("result", "success").counter().count())
                .isEqualTo(runsBefore + 1);
        assertThat(registry.get("ledger.reconciliation.last.success").gauge().value())
                .isBetween(started - 1, System.currentTimeMillis() / 1000.0 + 1);
    }
}
