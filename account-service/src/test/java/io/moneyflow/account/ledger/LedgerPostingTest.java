package io.moneyflow.account.ledger;

import io.moneyflow.account.support.IntegrationTestBase;
import io.moneyflow.account.transfer.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Двойная запись: проводки пополнений и переводов, повторы, отказы, откат, баланс журнала, неизменяемость. */
class LedgerPostingTest extends IntegrationTestBase {

    @Autowired
    PlatformTransactionManager txManager;
    @Autowired
    TransferService transferService;

    private ResultActions transfer(UUID transferId, UUID from, UUID to, String amount) throws Exception {
        String json = objectMapper.writeValueAsString(Map.of(
                "transferId", transferId.toString(),
                "initiatorId", ownerOf(from).toString(),
                "fromAccountId", from.toString(),
                "toAccountId", to.toString(),
                "amount", new BigDecimal(amount),
                "currency", "RUB"));
        return mockMvc.perform(post("/internal/transfers")
                .header("X-Internal-Token", internalToken)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private int transferStatus(UUID transferId, UUID from, UUID to, String amount) throws Exception {
        return transfer(transferId, from, to, amount).andReturn().getResponse().getStatus();
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private int entriesOf(UUID accountId) {
        return count("select count(*) from ledger_entries where account_id = ?", accountId);
    }

    /** Баланс по ledger: Σ CREDIT − Σ DEBIT. */
    private BigDecimal ledgerBalance(UUID accountId) {
        return jdbc.queryForObject(
                "select coalesce(sum(case direction when 'CREDIT' then amount else -amount end), 0) "
                        + "from ledger_entries where account_id = ?", BigDecimal.class, accountId);
    }

    // ------------------------------------------------------------------------------------ пополнение

    @Test
    void deposit_writesJournalWithSystemDebitAndClientCredit() {
        UUID account = newAccount("RUB", "0");

        accountService.deposit(account, new BigDecimal("12.50"), "k-" + UUID.randomUUID());

        UUID txId = jdbc.queryForObject(
                "select id from account_transactions where account_id = ?", UUID.class, account);
        UUID credit = jdbc.queryForObject(
                "select journal_id from ledger_entries where account_id = ?", UUID.class, account);
        assertThat(jdbc.queryForObject("select kind from ledger_journals where id = ?", String.class, credit))
                .isEqualTo("DEPOSIT");
        assertThat(jdbc.queryForObject("select transfer_id from ledger_journals where id = ?", UUID.class, credit))
                .isNull();

        List<Map<String, Object>> rows = jdbc.queryForList(
                "select direction, system_account, account_id, account_transaction_id, currency, amount "
                        + "from ledger_entries where journal_id = ? order by direction", credit);
        assertThat(rows).hasSize(2);
        Map<String, Object> clientRow = rows.get(0);
        assertThat(clientRow.get("direction")).isEqualTo("CREDIT");
        assertThat(clientRow.get("account_id")).isEqualTo(account);
        assertThat(clientRow.get("account_transaction_id")).isEqualTo(txId);
        assertThat(clientRow.get("system_account")).isNull();
        assertThat(((String) clientRow.get("currency")).trim()).isEqualTo("RUB");
        assertThat((BigDecimal) clientRow.get("amount")).isEqualByComparingTo("12.50");
        Map<String, Object> systemRow = rows.get(1);
        assertThat(systemRow.get("direction")).isEqualTo("DEBIT");
        assertThat(systemRow.get("system_account")).isEqualTo("EXTERNAL_FUNDING");
        assertThat(systemRow.get("account_id")).isNull();
        assertThat(systemRow.get("account_transaction_id")).isNull();
        assertThat((BigDecimal) systemRow.get("amount")).isEqualByComparingTo("12.50");
    }

    @Test
    void deposit_replayWithSameKey_addsNothing() {
        UUID account = newAccount("RUB", "0");
        String key = "k-" + UUID.randomUUID();

        accountService.deposit(account, new BigDecimal("5"), key);
        accountService.deposit(account, new BigDecimal("5"), key);

        assertThat(balanceOf(account)).isEqualByComparingTo("5");
        assertThat(entriesOf(account)).isEqualTo(1);
        assertThat(ledgerBalance(account)).isEqualByComparingTo("5");
    }

    @Test
    void deposit_refusedForPrecision_writesNothing() {
        UUID account = newAccount("RUB", "0");

        assertThatThrownBy(() -> accountService.deposit(account, new BigDecimal("1.001"), "k-" + UUID.randomUUID()))
                .isInstanceOf(RuntimeException.class);

        assertThat(entriesOf(account)).isZero();
        assertThat(balanceOf(account)).isEqualByComparingTo("0");
    }

    @Test
    void deposit_rolledBackByCaller_rollsBackLedgerToo() {
        UUID account = newAccount("RUB", "0");
        long journalsBefore = count("select count(*) from ledger_journals");

        TransactionTemplate tx = new TransactionTemplate(txManager);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            accountService.deposit(account, new BigDecimal("7"), "k-" + UUID.randomUUID());
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(balanceOf(account)).isEqualByComparingTo("0");
        assertThat(entriesOf(account)).isZero();
        assertThat(count("select count(*) from ledger_journals")).isEqualTo((int) journalsBefore);
    }

    // -------------------------------------------------------------------------------------- перевод

    @Test
    void transfer_writesOneJournalWithDebitAndCredit() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();

        assertThat(transferStatus(transferId, from, to, "30.25")).isEqualTo(201);

        assertThat(count("select count(*) from ledger_journals where transfer_id = ?", transferId)).isEqualTo(1);
        UUID journal = jdbc.queryForObject(
                "select id from ledger_journals where transfer_id = ?", UUID.class, transferId);
        assertThat(jdbc.queryForObject("select kind from ledger_journals where id = ?", String.class, journal))
                .isEqualTo("TRANSFER");

        List<Map<String, Object>> rows = jdbc.queryForList(
                "select e.direction, e.account_id, e.system_account, t.type, t.transfer_id as tx_transfer "
                        + "from ledger_entries e join account_transactions t on t.id = e.account_transaction_id "
                        + "where e.journal_id = ? order by e.direction", journal);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("direction")).isEqualTo("CREDIT");
        assertThat(rows.get(0).get("account_id")).isEqualTo(to);
        assertThat(rows.get(0).get("type")).isEqualTo("TRANSFER_CREDIT");
        assertThat(rows.get(1).get("direction")).isEqualTo("DEBIT");
        assertThat(rows.get(1).get("account_id")).isEqualTo(from);
        assertThat(rows.get(1).get("type")).isEqualTo("TRANSFER_DEBIT");
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("system_account")).isNull();
            assertThat(r.get("tx_transfer")).isEqualTo(transferId);
        });
        assertThat(ledgerBalance(from)).isEqualByComparingTo(balanceOf(from)).isEqualByComparingTo("69.75");
        assertThat(ledgerBalance(to)).isEqualByComparingTo(balanceOf(to)).isEqualByComparingTo("30.25");
    }

    @Test
    void transfer_rolledBackByCaller_rollsBackLedgerToo() {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        UUID initiator = ownerOf(from);

        TransactionTemplate tx = new TransactionTemplate(txManager);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            transferService.transfer(transferId, initiator, from, to, new BigDecimal("40"), "RUB");
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(count("select count(*) from ledger_journals where transfer_id = ?", transferId)).isZero();
        assertThat(entriesOf(to)).isZero();
        assertThat(balanceOf(from)).isEqualByComparingTo("100");
        assertThat(ledgerBalance(from)).isEqualByComparingTo("100");
    }

    @Test
    void concurrentDeposits_keepLedgerEqualToBalance() throws Exception {
        UUID account = newAccount("RUB", "0");

        runConcurrently(10, i -> () -> accountService.deposit(account, new BigDecimal("1"), "k-" + UUID.randomUUID()));

        assertThat(balanceOf(account)).isEqualByComparingTo("10");
        assertThat(ledgerBalance(account)).isEqualByComparingTo("10");
        assertThat(entriesOf(account)).isEqualTo(10);
    }

    @Test
    void transfer_replay_addsNothing() throws Exception {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();

        assertThat(transferStatus(transferId, from, to, "10")).isEqualTo(201);
        assertThat(transferStatus(transferId, from, to, "10")).isEqualTo(200);

        assertThat(count("select count(*) from ledger_journals where transfer_id = ?", transferId)).isEqualTo(1);
        assertThat(entriesOf(from)).isEqualTo(2);   // пополнение 100 и списание 10
        assertThat(entriesOf(to)).isEqualTo(1);
        assertThat(ledgerBalance(from)).isEqualByComparingTo("90");
    }

    @Test
    void transfer_insufficientFunds_writesNothing() throws Exception {
        UUID from = newAccount("RUB", "5");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();

        assertThat(transferStatus(transferId, from, to, "6")).isBetween(400, 499);

        assertThat(count("select count(*) from ledger_journals where transfer_id = ?", transferId)).isZero();
        assertThat(entriesOf(to)).isZero();
        assertThat(ledgerBalance(from)).isEqualByComparingTo(balanceOf(from)).isEqualByComparingTo("5");
    }

    @Test
    void transfer_refusedForPrecision_writesNothing() throws Exception {
        UUID from = newAccount("RUB", "5");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();

        assertThat(transferStatus(transferId, from, to, "1.001")).isEqualTo(422);

        assertThat(count("select count(*) from ledger_journals where transfer_id = ?", transferId)).isZero();
        assertThat(entriesOf(to)).isZero();
    }

    @Test
    void concurrentTransfersInBothDirections_keepLedgerEqualToBalances() throws Exception {
        UUID a = newAccount("RUB", "100");
        UUID b = newAccount("RUB", "100");
        List<UUID> ids = java.util.stream.IntStream.range(0, 20).mapToObj(i -> UUID.randomUUID()).toList();

        List<Integer> statuses = runConcurrently(20, i -> () ->
                i % 2 == 0 ? transferStatus(ids.get(i), a, b, "1") : transferStatus(ids.get(i), b, a, "2"));

        assertThat(statuses).allMatch(s -> s == 201);
        // 10 переводов a→b по 1 и 10 переводов b→a по 2: a получает 20 и отдаёт 10.
        assertThat(balanceOf(a)).isEqualByComparingTo("110");
        assertThat(balanceOf(b)).isEqualByComparingTo("90");
        assertThat(ledgerBalance(a)).isEqualByComparingTo("110");
        assertThat(ledgerBalance(b)).isEqualByComparingTo("90");
        for (UUID id : ids) {
            assertThat(count("select count(*) from ledger_journals where transfer_id = ?", id)).isEqualTo(1);
        }
    }

    @Test
    void everyJournalInDatabase_isBalanced() throws Exception {
        UUID from = newAccount("RUB", "10");
        UUID to = newAccount("RUB", "0");
        transferStatus(UUID.randomUUID(), from, to, "3");

        assertThat(count("select count(*) from (select journal_id, currency from ledger_entries "
                + "group by journal_id, currency "
                + "having sum(case direction when 'CREDIT' then amount else -amount end) <> 0) x")).isZero();
    }

    // ------------------------------------------------------------------- ограничения на уровне БД

    @Test
    void unbalancedJournal_isRejectedAtCommit_andNothingIsSaved() {
        UUID account = newAccount("RUB", "0");
        UUID journal = UUID.randomUUID();
        TransactionTemplate tx = new TransactionTemplate(txManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            jdbc.update("insert into ledger_journals (id, kind, created_at) values (?, 'DEPOSIT', now())", journal);
            jdbc.update("insert into ledger_entries (id, journal_id, system_account, currency, direction, amount, created_at) "
                    + "values (?, ?, 'EXTERNAL_FUNDING', 'RUB', 'DEBIT', 10, now())", UUID.randomUUID(), journal);
            jdbc.update("insert into ledger_entries (id, journal_id, account_id, currency, direction, amount, created_at) "
                    + "values (?, ?, ?, 'RUB', 'CREDIT', 9, now())", UUID.randomUUID(), journal, account);
        })).hasStackTraceContaining("is unbalanced");

        assertThat(count("select count(*) from ledger_journals where id = ?", journal)).isZero();
        assertThat(count("select count(*) from ledger_entries where journal_id = ?", journal)).isZero();
    }

    @Test
    void journalWithoutEntries_isRejectedAtCommit() {
        UUID journal = UUID.randomUUID();
        TransactionTemplate tx = new TransactionTemplate(txManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(status ->
                jdbc.update("insert into ledger_journals (id, kind, created_at) values (?, 'DEPOSIT', now())", journal)))
                .hasStackTraceContaining("has no entries");
    }

    @Test
    void entryCurrencyMustMatchAccountCurrency() {
        UUID account = newAccount("RUB", "0");
        UUID journal = UUID.randomUUID();
        TransactionTemplate tx = new TransactionTemplate(txManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            jdbc.update("insert into ledger_journals (id, kind, created_at) values (?, 'DEPOSIT', now())", journal);
            jdbc.update("insert into ledger_entries (id, journal_id, account_id, currency, direction, amount, created_at) "
                    + "values (?, ?, ?, 'USD', 'CREDIT', 1, now())", UUID.randomUUID(), journal, account);
        })).hasStackTraceContaining("fk_ledger_entries_account_currency");
    }

    @Test
    void entryMustReferenceExactlyOneAccount() {
        UUID account = newAccount("RUB", "1");
        UUID journal = jdbc.queryForObject(
                "select journal_id from ledger_entries where account_id = ?", UUID.class, account);

        assertThatThrownBy(() -> jdbc.update(
                "insert into ledger_entries (id, journal_id, account_id, system_account, currency, direction, amount, created_at) "
                        + "values (?, ?, ?, 'EXTERNAL_FUNDING', 'RUB', 'CREDIT', 1, now())",
                UUID.randomUUID(), journal, account)).hasMessageContaining("chk_ledger_entries_one_account");
        assertThatThrownBy(() -> jdbc.update(
                "insert into ledger_entries (id, journal_id, currency, direction, amount, created_at) "
                        + "values (?, ?, 'RUB', 'CREDIT', 1, now())",
                UUID.randomUUID(), journal)).hasMessageContaining("chk_ledger_entries_one_account");
    }

    @Test
    void secondJournalForSameTransfer_isRejected() throws Exception {
        UUID from = newAccount("RUB", "10");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        transferStatus(transferId, from, to, "1");

        assertThatThrownBy(() -> jdbc.update(
                "insert into ledger_journals (id, kind, transfer_id, created_at) values (?, 'TRANSFER', ?, now())",
                UUID.randomUUID(), transferId)).hasMessageContaining("uq_ledger_journals_transfer");
    }

    @Test
    void ledgerTables_areAppendOnly() {
        UUID account = newAccount("RUB", "1");
        UUID journal = jdbc.queryForObject(
                "select journal_id from ledger_entries where account_id = ?", UUID.class, account);

        assertThatThrownBy(() -> jdbc.update("update ledger_entries set amount = 5 where journal_id = ?", journal))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("delete from ledger_entries where journal_id = ?", journal))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("update ledger_journals set kind = 'TRANSFER' where id = ?", journal))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("delete from ledger_journals where id = ?", journal))
                .hasMessageContaining("append-only");
        assertThat(entriesOf(account)).isEqualTo(1);
    }
}
