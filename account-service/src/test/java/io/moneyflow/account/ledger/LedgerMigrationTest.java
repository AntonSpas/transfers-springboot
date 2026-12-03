package io.moneyflow.account.ledger;

import io.moneyflow.account.support.IntegrationTestBase;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Перенос существующих данных в V4: отдельная база того же контейнера, миграции до V3, данные «старой» схемы,
 * затем V4. Основная база тестов не затрагивается.
 */
class LedgerMigrationTest extends IntegrationTestBase {

    @Autowired
    PostgreSQLContainer<?> container;

    private DriverManagerDataSource dataSource(String database) {
        String url = "jdbc:postgresql://" + container.getHost() + ":" + container.getMappedPort(5432) + "/" + database;
        return new DriverManagerDataSource(url, container.getUsername(), container.getPassword());
    }

    private Flyway flyway(DriverManagerDataSource ds, String target) {
        return Flyway.configure().dataSource(ds).locations("classpath:db/migration").target(target).load();
    }

    /** Создаёт чистую базу и применяет миграции до V3 включительно. */
    private JdbcTemplate legacyDatabase(String database, DriverManagerDataSource[] holder) {
        jdbc.execute("drop database if exists " + database);
        jdbc.execute("create database " + database);
        DriverManagerDataSource ds = dataSource(database);
        flyway(ds, "3").migrate();
        holder[0] = ds;
        return new JdbcTemplate(ds);
    }

    private UUID legacyAccount(JdbcTemplate db, String currency, String balance) {
        UUID owner = UUID.randomUUID();
        db.update("insert into users (id, email, password_hash) values (?, ?, 'h')", owner, owner + "@test.local");
        UUID account = UUID.randomUUID();
        db.update("insert into accounts (id, owner_id, currency, balance) values (?, ?, ?, ?)",
                account, owner, currency, new BigDecimal(balance));
        return account;
    }

    private void legacyDeposit(JdbcTemplate db, UUID account, String amount, String balanceAfter) {
        db.update("insert into account_transactions (account_id, type, amount, balance_after) values (?, 'DEPOSIT', ?, ?)",
                account, new BigDecimal(amount), new BigDecimal(balanceAfter));
    }

    private void legacyTransferLeg(JdbcTemplate db, UUID account, String type, String amount, String balanceAfter,
                                   UUID transferId) {
        db.update("insert into account_transactions (account_id, type, amount, balance_after, transfer_id) "
                        + "values (?, ?, ?, ?, ?)", account, type, new BigDecimal(amount), new BigDecimal(balanceAfter), transferId);
    }

    @Test
    void v4_movesExistingDepositsAndTransfersIntoBalancedJournals() {
        DriverManagerDataSource[] holder = new DriverManagerDataSource[1];
        JdbcTemplate db = legacyDatabase("ledger_migration_ok", holder);
        UUID a = legacyAccount(db, "RUB", "70");
        UUID b = legacyAccount(db, "RUB", "30");
        UUID usd = legacyAccount(db, "USD", "5");
        UUID transferId = UUID.randomUUID();
        legacyDeposit(db, a, "100", "100");
        legacyDeposit(db, usd, "5", "5");
        legacyTransferLeg(db, a, "TRANSFER_DEBIT", "30", "70", transferId);
        legacyTransferLeg(db, b, "TRANSFER_CREDIT", "30", "30", transferId);

        flyway(holder[0], "4").migrate();

        assertThat(db.queryForObject("select count(*) from ledger_journals where kind = 'DEPOSIT'", Integer.class)).isEqualTo(2);
        assertThat(db.queryForObject("select count(*) from ledger_journals where kind = 'TRANSFER'", Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from ledger_journals where transfer_id = ?", Integer.class, transferId))
                .isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from ledger_entries", Integer.class)).isEqualTo(6);
        // каждая проводка account_transactions связана ровно с одной записью ledger
        assertThat(db.queryForObject("select count(*) from account_transactions t "
                + "where (select count(*) from ledger_entries e where e.account_transaction_id = t.id) <> 1", Integer.class)).isZero();
        // баланс по ledger совпадает с материализованным балансом
        List<Map<String, Object>> diffs = db.queryForList(
                "select a.id from accounts a where a.balance <> coalesce((select sum(case e.direction when 'CREDIT' "
                        + "then e.amount else -e.amount end) from ledger_entries e where e.account_id = a.id), 0)");
        assertThat(diffs).isEmpty();
        // у пополнений есть системная запись DEBIT в валюте счёта
        assertThat(db.queryForObject("select count(*) from ledger_entries where system_account = 'EXTERNAL_FUNDING' "
                + "and direction = 'DEBIT' and currency = 'USD' and amount = 5", Integer.class)).isEqualTo(1);
        // время записей берётся из проводок
        assertThat(db.queryForObject("select count(*) from ledger_entries e join account_transactions t "
                + "on t.id = e.account_transaction_id where e.created_at <> t.created_at", Integer.class)).isZero();
        // триггер баланса после миграции действует
        assertThatThrownBy(() -> db.update("insert into ledger_journals (id, kind, created_at) values (?, 'DEPOSIT', now())",
                UUID.randomUUID())).hasStackTraceContaining("has no entries");
    }

    @Test
    void v4_stopsOnIncompleteTransfer_andLeavesSchemaUntouched() {
        DriverManagerDataSource[] holder = new DriverManagerDataSource[1];
        JdbcTemplate db = legacyDatabase("ledger_migration_incomplete", holder);
        UUID a = legacyAccount(db, "RUB", "70");
        legacyTransferLeg(db, a, "TRANSFER_DEBIT", "30", "70", UUID.randomUUID());   // нет проводки зачисления

        assertThatThrownBy(() -> flyway(holder[0], "4").migrate())
                .isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("is incomplete or inconsistent");

        assertThat(db.queryForObject("select to_regclass('ledger_journals')::text", String.class)).isNull();
        assertThat(db.queryForObject("select count(*) from account_transactions", Integer.class)).isEqualTo(1);
    }

    @Test
    void v4_stopsWhenTransferLegsHaveDifferentAmounts() {
        DriverManagerDataSource[] holder = new DriverManagerDataSource[1];
        JdbcTemplate db = legacyDatabase("ledger_migration_amounts", holder);
        UUID a = legacyAccount(db, "RUB", "70");
        UUID b = legacyAccount(db, "RUB", "30");
        UUID transferId = UUID.randomUUID();
        legacyTransferLeg(db, a, "TRANSFER_DEBIT", "30", "70", transferId);
        legacyTransferLeg(db, b, "TRANSFER_CREDIT", "29", "29", transferId);

        assertThatThrownBy(() -> flyway(holder[0], "4").migrate())
                .isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("is incomplete or inconsistent");
    }
}
