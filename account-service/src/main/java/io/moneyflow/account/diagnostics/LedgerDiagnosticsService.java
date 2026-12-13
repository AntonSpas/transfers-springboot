package io.moneyflow.account.diagnostics;

import io.moneyflow.account.ledger.LedgerEntryRepository;
import io.moneyflow.account.ledger.LedgerJournal;
import io.moneyflow.account.ledger.LedgerJournalRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
class LedgerDiagnosticsService {

    private final LedgerJournalRepository journals;
    private final LedgerEntryRepository entries;

    LedgerDiagnosticsService(LedgerJournalRepository journals, LedgerEntryRepository entries) {
        this.journals = journals;
        this.entries = entries;
    }

    /**
     * REPEATABLE_READ: журнал перевода и журнал возврата читаются из одного снимка. Неизвестный перевод даёт пустой
     * список, а не 404: account-service не знает, существует ли перевод без проводок.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    LedgerDiagnosticsResponse find(UUID transferId) {
        List<LedgerJournal> found = new ArrayList<>();
        journals.findByTransferId(transferId).ifPresent(transfer -> {
            found.add(transfer);
            journals.findByReversesJournalId(transfer.getId()).ifPresent(found::add);
        });
        return new LedgerDiagnosticsResponse(transferId, found.stream()
                .map(journal -> LedgerDiagnosticsResponse.Journal.from(journal,
                        entries.findByJournalIdOrderByDirectionDescIdAsc(journal.getId())))
                .toList());
    }
}
