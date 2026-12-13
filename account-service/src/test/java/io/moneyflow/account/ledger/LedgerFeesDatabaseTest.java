package io.moneyflow.account.ledger;

import io.moneyflow.account.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Миграция V5: системный счёт {@code FEES} и правила отложенного триггера журнала. Записи вставляются напрямую в БД,
 * в обход сервисов: проверяется сама схема, а не приложение.
 */
class LedgerFeesDatabaseTest extends IntegrationTestBase {

    @Autowired
    PlatformTransactionManager txManager;

    private void journal(UUID id, String kind, UUID transferId) {
        jdbc.update("insert into ledger_journals (id, kind, transfer_id, created_at) values (?, ?, ?, now())",
                id, kind, transferId);
    }

    private void clientEntry(UUID journal, UUID account, String direction, String amount) {
        jdbc.update("insert into ledger_entries (id, journal_id, account_id, currency, direction, amount, created_at) "
                + "values (?, ?, ?, 'RUB', ?, ?::numeric, now())", UUID.randomUUID(), journal, account, direction, amount);
    }

    private void systemEntry(UUID journal, String systemAccount, String direction, String amount) {
        jdbc.update("insert into ledger_entries (id, journal_id, system_account, currency, direction, amount, created_at) "
                + "values (?, ?, ?, 'RUB', ?, ?::numeric, now())", UUID.randomUUID(), journal, systemAccount, direction, amount);
    }

    private int entries(UUID journal) {
        Integer n = jdbc.queryForObject("select count(*) from ledger_entries where journal_id = ?", Integer.class, journal);
        return n == null ? 0 : n;
    }

    private void inTransaction(Runnable work) {
        new TransactionTemplate(txManager).executeWithoutResult(status -> work.run());
    }

    @Test
    void transferJournalWithFeesCredit_commits() {
        UUID from = newAccount("RUB", "0");
        UUID to = newAccount("RUB", "0");
        UUID journal = UUID.randomUUID();

        inTransaction(() -> {
            journal(journal, "TRANSFER", UUID.randomUUID());
            clientEntry(journal, from, "DEBIT", "101.00");
            clientEntry(journal, to, "CREDIT", "100.00");
            systemEntry(journal, "FEES", "CREDIT", "1.00");
        });

        assertThat(entries(journal)).isEqualTo(3);
    }

    @Test
    void transferJournalWithoutSystemEntries_stillCommits() {
        UUID from = newAccount("RUB", "0");
        UUID to = newAccount("RUB", "0");
        UUID journal = UUID.randomUUID();

        inTransaction(() -> {
            journal(journal, "TRANSFER", UUID.randomUUID());
            clientEntry(journal, from, "DEBIT", "100.00");
            clientEntry(journal, to, "CREDIT", "100.00");
        });

        assertThat(entries(journal)).isEqualTo(2);
    }

    @Test
    void transferJournal_withFeesNotMatchingDebit_isRejected() {
        UUID from = newAccount("RUB", "0");
        UUID to = newAccount("RUB", "0");
        UUID journal = UUID.randomUUID();

        assertThatThrownBy(() -> inTransaction(() -> {
            journal(journal, "TRANSFER", UUID.randomUUID());
            clientEntry(journal, from, "DEBIT", "101.00");
            clientEntry(journal, to, "CREDIT", "100.00");
            systemEntry(journal, "FEES", "CREDIT", "0.50");
        })).hasStackTraceContaining("is unbalanced");

        assertThat(entries(journal)).isZero();
    }

    @Test
    void transferJournal_withFeesDebit_isRejected() {
        UUID from = newAccount("RUB", "0");
        UUID to = newAccount("RUB", "0");
        UUID journal = UUID.randomUUID();

        // журнал сбалансирован (DEBIT 99 + 1 = CREDIT 100), но комиссия может быть только CREDIT
        assertThatThrownBy(() -> inTransaction(() -> {
            journal(journal, "TRANSFER", UUID.randomUUID());
            clientEntry(journal, from, "DEBIT", "99.00");
            systemEntry(journal, "FEES", "DEBIT", "1.00");
            clientEntry(journal, to, "CREDIT", "100.00");
        })).hasStackTraceContaining("may contain only one system entry, a CREDIT of FEES");

        assertThat(entries(journal)).isZero();
    }

    @Test
    void transferJournal_withTwoFeesEntries_isRejected() {
        UUID from = newAccount("RUB", "0");
        UUID to = newAccount("RUB", "0");
        UUID journal = UUID.randomUUID();

        assertThatThrownBy(() -> inTransaction(() -> {
            journal(journal, "TRANSFER", UUID.randomUUID());
            clientEntry(journal, from, "DEBIT", "102.00");
            clientEntry(journal, to, "CREDIT", "100.00");
            systemEntry(journal, "FEES", "CREDIT", "1.00");
            systemEntry(journal, "FEES", "CREDIT", "1.00");
        })).hasStackTraceContaining("may contain only one system entry, a CREDIT of FEES");

        assertThat(entries(journal)).isZero();
    }

    @Test
    void transferJournal_withExternalFunding_isRejected() {
        UUID to = newAccount("RUB", "0");
        UUID journal = UUID.randomUUID();

        assertThatThrownBy(() -> inTransaction(() -> {
            journal(journal, "TRANSFER", UUID.randomUUID());
            systemEntry(journal, "EXTERNAL_FUNDING", "DEBIT", "50.00");
            clientEntry(journal, to, "CREDIT", "50.00");
        })).hasStackTraceContaining("may contain only one system entry, a CREDIT of FEES");

        assertThat(entries(journal)).isZero();
    }

    @Test
    void depositJournal_withFeesInsteadOfExternalFunding_isRejected() {
        UUID account = newAccount("RUB", "0");
        UUID journal = UUID.randomUUID();

        assertThatThrownBy(() -> inTransaction(() -> {
            journal(journal, "DEPOSIT", null);
            systemEntry(journal, "FEES", "DEBIT", "10.00");
            clientEntry(journal, account, "CREDIT", "10.00");
        })).hasStackTraceContaining("must contain exactly one DEBIT of a system account");

        assertThat(entries(journal)).isZero();
    }

    @Test
    void depositJournal_withExternalFundingDebit_stillCommits() {
        UUID account = newAccount("RUB", "0");
        UUID journal = UUID.randomUUID();

        inTransaction(() -> {
            journal(journal, "DEPOSIT", null);
            systemEntry(journal, "EXTERNAL_FUNDING", "DEBIT", "10.00");
            clientEntry(journal, account, "CREDIT", "10.00");
        });

        assertThat(entries(journal)).isEqualTo(2);
    }

    @Test
    void unknownSystemAccount_isRejectedByCheckConstraint() {
        UUID journal = UUID.randomUUID();

        assertThatThrownBy(() -> inTransaction(() -> {
            journal(journal, "TRANSFER", UUID.randomUUID());
            systemEntry(journal, "SUSPENSE", "CREDIT", "1.00");
        })).hasStackTraceContaining("chk_ledger_entries_system_account");
    }
}
