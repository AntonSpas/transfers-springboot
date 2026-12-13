package io.moneyflow.account.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

    /** Записи одного журнала: сначала DEBIT, потом CREDIT (индекс {@code idx_ledger_entries_journal}). */
    List<LedgerEntry> findByJournalIdOrderByDirectionDescIdAsc(UUID journalId);
}
