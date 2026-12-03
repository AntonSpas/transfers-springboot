package io.moneyflow.account.ledger;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Единственное место, где пишется ledger. Вызывается из пополнения и перевода внутри их транзакции
 * ({@code MANDATORY}: без внешней транзакции метод падает, а не пишет журнал отдельно от баланса).
 * <p>
 * Баланс журнала (Σ DEBIT = Σ CREDIT в каждой валюте) проверяет отложенный триггер БД при commit.
 * Повтор уже выполненной операции сюда не доходит: сервисы возвращают сохранённый результат раньше.
 */
@Service
public class LedgerService {

    private final LedgerJournalRepository journals;
    private final LedgerEntryRepository entries;
    private final EntityManager em;
    private final Clock clock;

    public LedgerService(LedgerJournalRepository journals, LedgerEntryRepository entries,
                         EntityManager em, Clock clock) {
        this.journals = journals;
        this.entries = entries;
        this.em = em;
        this.clock = clock;
    }

    /** Пополнение: DEBIT системного {@code EXTERNAL_FUNDING}, CREDIT счёта клиента. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID recordDeposit(UUID accountId, String currency, BigDecimal amount, UUID accountTransactionId) {
        Instant now = now();
        // Записи ссылаются на проводку внешним ключом без отсрочки: проводка должна уже лежать в БД.
        em.flush();
        LedgerJournal journal = journals.save(LedgerJournal.deposit(now));
        em.flush();
        entries.save(LedgerEntry.system(journal.getId(), SystemAccount.EXTERNAL_FUNDING, currency,
                EntryDirection.DEBIT, amount, now));
        entries.save(LedgerEntry.client(journal.getId(), accountId, accountTransactionId, currency,
                EntryDirection.CREDIT, amount, now));
        return journal.getId();
    }

    /** Перевод: DEBIT счёта отправителя, CREDIT счёта получателя. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID recordTransfer(UUID transferId, String currency, BigDecimal amount,
                               UUID fromAccountId, UUID debitTransactionId,
                               UUID toAccountId, UUID creditTransactionId) {
        Instant now = now();
        em.flush();
        LedgerJournal journal = journals.save(LedgerJournal.transfer(transferId, now));
        em.flush();
        entries.save(LedgerEntry.client(journal.getId(), fromAccountId, debitTransactionId, currency,
                EntryDirection.DEBIT, amount, now));
        entries.save(LedgerEntry.client(journal.getId(), toAccountId, creditTransactionId, currency,
                EntryDirection.CREDIT, amount, now));
        return journal.getId();
    }

    /** PostgreSQL хранит микросекунды; усечение делает значение в памяти равным значению в БД. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
