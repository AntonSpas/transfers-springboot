package io.moneyflow.account.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface LedgerJournalRepository extends JpaRepository<LedgerJournal, UUID> {

    /** Журнал перевода по id перевода (один на перевод, UNIQUE). У возврата transfer_id пустой, его тут нет. */
    Optional<LedgerJournal> findByTransferId(UUID transferId);

    /** Журнал возврата, отменяющий данный журнал перевода (не больше одного, UNIQUE). */
    Optional<LedgerJournal> findByReversesJournalId(UUID reversesJournalId);
}
