package io.moneyflow.account.diagnostics;

import io.moneyflow.account.ledger.EntryDirection;
import io.moneyflow.account.ledger.JournalKind;
import io.moneyflow.account.ledger.LedgerEntry;
import io.moneyflow.account.ledger.LedgerJournal;
import io.moneyflow.account.ledger.SystemAccount;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Журналы ledger одного перевода: сам перевод и, если был, возврат. Остатков, id пользователей, ссылок на проводки
 * account_transactions и ключей идемпотентности здесь нет намеренно.
 */
public record LedgerDiagnosticsResponse(UUID transferId, List<Journal> journals) {

    public record Journal(
            UUID id,
            JournalKind kind,
            UUID reversesJournalId,
            Instant createdAt,
            List<Entry> entries
    ) {

        static Journal from(LedgerJournal journal, List<LedgerEntry> entries) {
            return new Journal(journal.getId(), journal.getKind(), journal.getReversesJournalId(),
                    journal.getCreatedAt(), entries.stream().map(Entry::from).toList());
        }
    }

    /** Заполнено ровно одно из двух: {@code accountId} (счёт клиента) или {@code systemAccount}. */
    public record Entry(
            UUID id,
            UUID accountId,
            SystemAccount systemAccount,
            EntryDirection direction,
            BigDecimal amount,
            String currency
    ) {

        static Entry from(LedgerEntry entry) {
            return new Entry(entry.getId(), entry.getAccountId(), entry.getSystemAccount(), entry.getDirection(),
                    entry.getAmount(), entry.getCurrency());
        }
    }
}
