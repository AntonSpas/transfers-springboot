package io.moneyflow.account.ledger;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.moneyflow.account.ledger.LedgerReconciliation.Check;
import io.moneyflow.account.ledger.LedgerReconciliation.Result;
import io.moneyflow.account.support.IntegrationTestBase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Сверка на отдельных базах того же контейнера: данные старой схемы переносятся миграцией V4 (она строит
 * согласованный ledger), поэтому у чистой базы расхождений ровно ноль, а каждая поломка даёт ровно одно.
 * Общая база тестов для этого не годится: часть тестов создаёт данные в обход сервисов.
 */
class LedgerReconciliationDatabaseTest extends IntegrationTestBase {

    @Autowired
    PostgreSQLContainer<?> container;

    /** База с данными: счета a (RUB, 70) и b (RUB, 30), пополнение 100 и перевод 30 a → b, уже в ledger. */
    private static class Fixture {
        DriverManagerDataSource dataSource;
        JdbcTemplate db;
        MeterRegistry meters = new SimpleMeterRegistry();
        LedgerReconciliation reconciliation;
        UUID ownerA = UUID.randomUUID();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
    }

    private DriverManagerDataSource dataSource(String database) {
        String url = "jdbc:postgresql://" + container.getHost() + ":" + container.getMappedPort(5432) + "/" + database;
        return new DriverManagerDataSource(url, container.getUsername(), container.getPassword());
    }

    private DriverManagerDataSource freshDatabase(String database) {
        jdbc.execute("drop database if exists " + database);
        jdbc.execute("create database " + database);
        return dataSource(database);
    }

    private LedgerReconciliation reconciliationOn(DriverManagerDataSource ds, MeterRegistry meters) {
        return new LedgerReconciliation(ds, new DataSourceTransactionManager(ds), Clock.systemUTC(), meters);
    }

    private Fixture fixture(String database) {
        Fixture f = new Fixture();
        f.dataSource = freshDatabase(database);
        Flyway.configure().dataSource(f.dataSource).locations("classpath:db/migration").target("3").load().migrate();
        f.db = new JdbcTemplate(f.dataSource);
        UUID ownerB = UUID.randomUUID();
        f.db.update("insert into users (id, email, password_hash) values (?, ?, 'h')", f.ownerA, f.ownerA + "@test.local");
        f.db.update("insert into users (id, email, password_hash) values (?, ?, 'h')", ownerB, ownerB + "@test.local");
        f.db.update("insert into accounts (id, owner_id, currency, balance) values (?, ?, 'RUB', 70)", f.a, f.ownerA);
        f.db.update("insert into accounts (id, owner_id, currency, balance) values (?, ?, 'RUB', 30)", f.b, ownerB);
        f.db.update("insert into account_transactions (account_id, type, amount, balance_after) values (?, 'DEPOSIT', 100, 100)", f.a);
        UUID transferId = UUID.randomUUID();
        f.db.update("insert into account_transactions (account_id, type, amount, balance_after, transfer_id) "
                + "values (?, 'TRANSFER_DEBIT', 30, 70, ?)", f.a, transferId);
        f.db.update("insert into account_transactions (account_id, type, amount, balance_after, transfer_id) "
                + "values (?, 'TRANSFER_CREDIT', 30, 30, ?)", f.b, transferId);
        Flyway.configure().dataSource(f.dataSource).locations("classpath:db/migration").load().migrate();
        f.reconciliation = reconciliationOn(f.dataSource, f.meters);
        return f;
    }

    /** Перехватывает записи лога сверки на время теста. */
    private static class LogCapture implements AutoCloseable {
        private final Logger logger = (Logger) LoggerFactory.getLogger(LedgerReconciliation.class);
        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        LogCapture() {
            appender.start();
            logger.addAppender(appender);
        }

        List<String> errors() {
            return appender.list.stream().filter(e -> e.getLevel() == Level.ERROR)
                    .map(ILoggingEvent::getFormattedMessage).toList();
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
        }
    }

    private static long mismatches(Fixture f, Check check) {
        return (long) f.meters.get("ledger.reconciliation.mismatches").tag("check", check.tag).gauge().value();
    }

    @Test
    void consistentDatabase_hasNoMismatchesAndLogsNoError() {
        Fixture f = fixture("ledger_recon_clean");

        try (LogCapture log = new LogCapture()) {
            Result result = f.reconciliation.runOnce();

            assertThat(result.total()).isZero();
            for (Check check : Check.values()) {
                assertThat(result.of(check).count()).isZero();
                assertThat(result.of(check).sample()).isEmpty();
                assertThat(mismatches(f, check)).isZero();
            }
            assertThat(log.errors()).isEmpty();
        }
        assertThat(f.meters.get("ledger.reconciliation.runs").tag("result", "success").counter().count()).isEqualTo(1);
        assertThat(f.meters.get("ledger.reconciliation.last.success").gauge().value()).isPositive();
    }

    @Test
    void corruptedBalance_isFoundLoggedWithoutAmountsAndNotFixed() {
        Fixture f = fixture("ledger_recon_balance");
        f.db.update("update accounts set balance = 777.77 where id = ?", f.a);

        try (LogCapture log = new LogCapture()) {
            Result result = f.reconciliation.runOnce();

            assertThat(result.of(Check.BALANCE).count()).isEqualTo(1);
            assertThat(result.of(Check.BALANCE).sample()).containsExactly(f.a);
            assertThat(result.of(Check.MISSING_ENTRY).count()).isZero();
            assertThat(result.of(Check.UNBALANCED_JOURNAL).count()).isZero();
            assertThat(mismatches(f, Check.BALANCE)).isEqualTo(1);

            assertThat(log.errors()).hasSize(1);
            String message = log.errors().get(0);
            assertThat(message).contains("balance=1").contains(f.a.toString());
            assertThat(message).doesNotContain("777.77").doesNotContain(f.ownerA.toString());
        }
        // ничего не исправляется
        assertThat(f.db.queryForObject("select balance from accounts where id = ?", BigDecimal.class, f.a))
                .isEqualByComparingTo("777.77");
    }

    @Test
    void transactionWithoutEntry_isFound() {
        Fixture f = fixture("ledger_recon_missing");
        f.db.update("insert into account_transactions (account_id, type, amount, balance_after, idempotency_key) "
                + "values (?, 'DEPOSIT', 1, 71, 'k1')", f.a);

        Result result = f.reconciliation.runOnce();

        assertThat(result.of(Check.MISSING_ENTRY).count()).isEqualTo(1);
        assertThat(result.of(Check.BALANCE).count()).isZero();
        assertThat(result.of(Check.UNBALANCED_JOURNAL).count()).isZero();
    }

    @Test
    void unbalancedAndEmptyJournals_areFound() {
        Fixture f = fixture("ledger_recon_journals");
        // обычные ограничения БД такие журналы не пропустили бы: отключаем отложенные триггеры, чтобы проверить сверку
        f.db.execute("alter table ledger_entries disable trigger trg_ledger_entries_balanced");
        f.db.execute("alter table ledger_journals disable trigger trg_ledger_journals_balanced");
        UUID unbalanced = UUID.randomUUID();
        f.db.update("insert into ledger_journals (id, kind, created_at) values (?, 'DEPOSIT', now())", unbalanced);
        f.db.update("insert into ledger_entries (id, journal_id, system_account, currency, direction, amount, created_at) "
                + "values (?, ?, 'EXTERNAL_FUNDING', 'RUB', 'DEBIT', 10, now())", UUID.randomUUID(), unbalanced);
        UUID empty = UUID.randomUUID();
        f.db.update("insert into ledger_journals (id, kind, created_at) values (?, 'DEPOSIT', now())", empty);

        Result result = f.reconciliation.runOnce();

        assertThat(result.of(Check.UNBALANCED_JOURNAL).count()).isEqualTo(2);
        assertThat(result.of(Check.UNBALANCED_JOURNAL).sample()).containsExactlyInAnyOrder(unbalanced, empty);
        assertThat(result.of(Check.BALANCE).count()).isZero();
        assertThat(result.of(Check.MISSING_ENTRY).count()).isZero();
    }

    @Test
    void reversalJournalThatIsNotTheInverse_isFound() {
        Fixture f = fixture("ledger_recon_reversal");
        UUID original = f.db.queryForObject(
                "select id from ledger_journals where kind = 'TRANSFER'", UUID.class);
        // обычные ограничения БД такой журнал не пропустили бы: отключаем отложенные триггеры
        f.db.execute("alter table ledger_entries disable trigger trg_ledger_entries_balanced");
        f.db.execute("alter table ledger_journals disable trigger trg_ledger_journals_balanced");
        UUID reversal = UUID.randomUUID();
        f.db.update("insert into ledger_journals (id, kind, reverses_journal_id, created_at) "
                + "values (?, 'REVERSAL', ?, now())", reversal, original);
        // те же направления и суммы, что у исходного журнала: баланс сходится, но записи не обратны
        f.db.update("insert into ledger_entries (id, journal_id, account_id, currency, direction, amount, created_at) "
                + "select gen_random_uuid(), ?, account_id, currency, direction, amount, now() "
                + "from ledger_entries where journal_id = ?", reversal, original);

        Result result = f.reconciliation.runOnce();

        assertThat(result.of(Check.REVERSAL).count()).isEqualTo(1);
        assertThat(result.of(Check.REVERSAL).sample()).containsExactly(reversal);
        assertThat(result.of(Check.UNBALANCED_JOURNAL).count()).isZero();
        assertThat(mismatches(f, Check.REVERSAL)).isEqualTo(1);
    }

    @Test
    void mismatchesDisappearFromMetricsWhenDataIsFixed() {
        Fixture f = fixture("ledger_recon_recover");
        f.db.update("update accounts set balance = 5 where id = ?", f.a);
        f.reconciliation.runOnce();
        assertThat(mismatches(f, Check.BALANCE)).isEqualTo(1);

        f.db.update("update accounts set balance = 70 where id = ?", f.a);
        f.reconciliation.runOnce();

        assertThat(mismatches(f, Check.BALANCE)).isZero();
    }

    @Test
    void failedRun_isCountedAndKeepsPreviousMetrics() {
        // база без таблиц: запросы падают
        DriverManagerDataSource empty = freshDatabase("ledger_recon_empty");
        MeterRegistry meters = new SimpleMeterRegistry();
        LedgerReconciliation reconciliation = reconciliationOn(empty, meters);

        assertThatThrownBy(reconciliation::runOnce).isInstanceOf(DataAccessException.class);

        assertThat(meters.get("ledger.reconciliation.runs").tag("result", "error").counter().count()).isEqualTo(1);
        assertThat(meters.get("ledger.reconciliation.runs").tag("result", "success").counter().count()).isZero();
        assertThat(meters.get("ledger.reconciliation.last.success").gauge().value()).isNaN();
        assertThat(meters.get("ledger.reconciliation.mismatches").tag("check", "balance").gauge().value()).isZero();
    }
}
