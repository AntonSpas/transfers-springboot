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
 * Миграция V6: журнал REVERSAL и его правила в БД. Записи вставляются напрямую, в обход сервисов:
 * проверяется сама схема, а не приложение.
 */
class LedgerReversalDatabaseTest extends IntegrationTestBase {

    @Autowired
    PlatformTransactionManager txManager;

    private void inTransaction(Runnable work) {
        new TransactionTemplate(txManager).executeWithoutResult(status -> work.run());
    }

    private void transferJournal(UUID id) {
        jdbc.update("insert into ledger_journals (id, kind, transfer_id, created_at) values (?, 'TRANSFER', ?, now())",
                id, UUID.randomUUID());
    }

    private void reversalJournal(UUID id, UUID reverses) {
        jdbc.update("insert into ledger_journals (id, kind, reverses_journal_id, created_at) values (?, 'REVERSAL', ?, now())",
                id, reverses);
    }

    private void client(UUID journal, UUID account, String direction, String amount) {
        jdbc.update("insert into ledger_entries (id, journal_id, account_id, currency, direction, amount, created_at) "
                + "values (?, ?, ?, 'RUB', ?, ?::numeric, now())", UUID.randomUUID(), journal, account, direction, amount);
    }

    private void fees(UUID journal, String direction, String amount) {
        jdbc.update("insert into ledger_entries (id, journal_id, system_account, currency, direction, amount, created_at) "
                + "values (?, ?, 'FEES', 'RUB', ?, ?::numeric, now())", UUID.randomUUID(), journal, direction, amount);
    }

    /** Исходный перевод 100 с комиссией 1: A −101, B +100, FEES +1. */
    private UUID original(UUID a, UUID b) {
        UUID id = UUID.randomUUID();
        inTransaction(() -> {
            transferJournal(id);
            client(id, a, "DEBIT", "101.00");
            client(id, b, "CREDIT", "100.00");
            fees(id, "CREDIT", "1.00");
        });
        return id;
    }

    @Test
    void exactInverse_commits() {
        UUID a = newAccount("RUB", "0");
        UUID b = newAccount("RUB", "0");
        UUID original = original(a, b);
        UUID reversal = UUID.randomUUID();

        inTransaction(() -> {
            reversalJournal(reversal, original);
            client(reversal, b, "DEBIT", "100.00");
            client(reversal, a, "CREDIT", "101.00");
            fees(reversal, "DEBIT", "1.00");
        });

        assertThat(jdbc.queryForObject("select count(*) from ledger_entries where journal_id = ?", Integer.class, reversal))
                .isEqualTo(3);
    }

    @Test
    void secondReversalOfSameJournal_isRejected() {
        UUID a = newAccount("RUB", "0");
        UUID b = newAccount("RUB", "0");
        UUID original = original(a, b);
        inTransaction(() -> {
            UUID first = UUID.randomUUID();
            reversalJournal(first, original);
            client(first, b, "DEBIT", "100.00");
            client(first, a, "CREDIT", "101.00");
            fees(first, "DEBIT", "1.00");
        });

        assertThatThrownBy(() -> reversalJournal(UUID.randomUUID(), original))
                .hasMessageContaining("uq_ledger_journals_reverses");
    }

    @Test
    void reversalMustReferenceAJournal_andOnlyReversalsMay() {
        UUID a = newAccount("RUB", "0");
        UUID b = newAccount("RUB", "0");
        UUID original = original(a, b);

        assertThatThrownBy(() -> jdbc.update("insert into ledger_journals (id, kind, created_at) "
                + "values (?, 'REVERSAL', now())", UUID.randomUUID()))
                .hasMessageContaining("chk_ledger_journals_reverses");
        assertThatThrownBy(() -> jdbc.update("insert into ledger_journals (id, kind, transfer_id, reverses_journal_id, "
                + "created_at) values (?, 'TRANSFER', ?, ?, now())", UUID.randomUUID(), UUID.randomUUID(), original))
                .hasMessageContaining("chk_ledger_journals_reverses");
    }

    @Test
    void reversalOfReversal_isRejected() {
        UUID a = newAccount("RUB", "0");
        UUID b = newAccount("RUB", "0");
        UUID original = original(a, b);
        UUID reversal = UUID.randomUUID();
        inTransaction(() -> {
            reversalJournal(reversal, original);
            client(reversal, b, "DEBIT", "100.00");
            client(reversal, a, "CREDIT", "101.00");
            fees(reversal, "DEBIT", "1.00");
        });

        assertThatThrownBy(() -> inTransaction(() -> {
            UUID again = UUID.randomUUID();
            reversalJournal(again, reversal);
            client(again, a, "DEBIT", "101.00");
            client(again, b, "CREDIT", "100.00");
            fees(again, "CREDIT", "1.00");
        })).hasStackTraceContaining("must reverse a transfer journal");
    }

    @Test
    void balancedButNotInverse_isRejected() {
        UUID a = newAccount("RUB", "0");
        UUID b = newAccount("RUB", "0");
        UUID c = newAccount("RUB", "0");

        // комиссия не возвращена (отправитель получает 100 вместо 101)
        UUID o1 = original(a, b);
        assertThatThrownBy(() -> inTransaction(() -> {
            UUID r = UUID.randomUUID();
            reversalJournal(r, o1);
            client(r, b, "DEBIT", "100.00");
            client(r, a, "CREDIT", "100.00");
        })).hasStackTraceContaining("inverse entries");

        // деньги вернулись на другой счёт
        UUID o2 = original(a, b);
        assertThatThrownBy(() -> inTransaction(() -> {
            UUID r = UUID.randomUUID();
            reversalJournal(r, o2);
            client(r, b, "DEBIT", "100.00");
            client(r, c, "CREDIT", "101.00");
            fees(r, "DEBIT", "1.00");
        })).hasStackTraceContaining("inverse entries");

        // лишняя сбалансированная пара записей
        UUID o3 = original(a, b);
        assertThatThrownBy(() -> inTransaction(() -> {
            UUID r = UUID.randomUUID();
            reversalJournal(r, o3);
            client(r, b, "DEBIT", "100.00");
            client(r, a, "CREDIT", "101.00");
            fees(r, "DEBIT", "1.00");
            client(r, c, "DEBIT", "5.00");
            client(r, a, "CREDIT", "5.00");
        })).hasStackTraceContaining("inverse entries");
    }

    @Test
    void reversalWithoutEntries_isRejected() {
        UUID a = newAccount("RUB", "0");
        UUID b = newAccount("RUB", "0");
        UUID original = original(a, b);

        assertThatThrownBy(() -> inTransaction(() -> reversalJournal(UUID.randomUUID(), original)))
                .hasStackTraceContaining("has no entries");
    }

    @Test
    void reversalTransactionTypes_followTransferIdRule() {
        UUID a = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();

        jdbc.update("insert into account_transactions (account_id, type, amount, balance_after, transfer_id) "
                + "values (?, 'REVERSAL_DEBIT', 1, 0, ?)", a, transferId);

        assertThatThrownBy(() -> jdbc.update("insert into account_transactions (account_id, type, amount, balance_after) "
                + "values (?, 'REVERSAL_CREDIT', 1, 1)", a)).hasMessageContaining("chk_acc_tx_transfer_id");
        assertThatThrownBy(() -> jdbc.update("insert into account_transactions (account_id, type, amount, balance_after, "
                + "transfer_id) values (?, 'REVERSAL_DEBIT', 1, 0, ?)", a, transferId))
                .hasMessageContaining("uq_acc_tx_transfer_type");
    }
}
