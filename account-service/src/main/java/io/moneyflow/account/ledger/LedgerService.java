package io.moneyflow.account.ledger;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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

    static final String FEES_METRIC = "ledger.fees";
    static final String REVERSALS_METRIC = "ledger.reversals";

    private final LedgerJournalRepository journals;
    private final LedgerEntryRepository entries;
    private final EntityManager em;
    private final Clock clock;
    private final Counter fees;
    private final Counter reversals;

    public LedgerService(LedgerJournalRepository journals, LedgerEntryRepository entries,
                         EntityManager em, Clock clock, MeterRegistry meters) {
        this.journals = journals;
        this.entries = entries;
        this.em = em;
        this.clock = clock;
        this.fees = Counter.builder(FEES_METRIC)
                .description("Комиссии, записанные в ledger (переводы с комиссией больше нуля)")
                .register(meters);
        this.reversals = Counter.builder(REVERSALS_METRIC)
                .description("Возвраты переводов, записанные в ledger")
                .register(meters);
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

    /**
     * Перевод: DEBIT счёта отправителя на {@code amount + fee}, CREDIT счёта получателя на {@code amount} и, если
     * комиссия больше нуля, CREDIT системного {@code FEES} на {@code fee}. Нулевая комиссия записи {@code FEES}
     * не создаёт (системных записей у такого перевода нет, как до V5).
     *
     * @param amount сумма, которую получает получатель
     * @param fee    комиссия, не меньше 0; платит отправитель сверх суммы
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID recordTransfer(UUID transferId, String currency, BigDecimal amount, BigDecimal fee,
                               UUID fromAccountId, UUID debitTransactionId,
                               UUID toAccountId, UUID creditTransactionId) {
        if (fee == null || fee.signum() < 0) {
            throw new IllegalArgumentException("Fee must not be negative");
        }
        Instant now = now();
        em.flush();
        LedgerJournal journal = journals.save(LedgerJournal.transfer(transferId, now));
        em.flush();
        entries.save(LedgerEntry.client(journal.getId(), fromAccountId, debitTransactionId, currency,
                EntryDirection.DEBIT, amount.add(fee), now));
        entries.save(LedgerEntry.client(journal.getId(), toAccountId, creditTransactionId, currency,
                EntryDirection.CREDIT, amount, now));
        if (fee.signum() > 0) {
            entries.save(LedgerEntry.system(journal.getId(), SystemAccount.FEES, currency,
                    EntryDirection.CREDIT, fee, now));
            incrementAfterCommit(fees);
        }
        return journal.getId();
    }

    /**
     * Возврат перевода: отдельный журнал вида REVERSAL со ссылкой на журнал исходного перевода. Записи обратны исходным:
     * CREDIT счёта отправителя на {@code amount + fee}, DEBIT счёта получателя на {@code amount} и, если комиссия
     * больше нуля, DEBIT системного {@code FEES} на {@code fee}. Исходный журнал не меняется (ledger только добавляет).
     * Что журнал возврата ровно обратен исходному, при commit проверяет триггер БД (V6).
     *
     * @param amount сумма исходного перевода (то, что получатель возвращает)
     * @param fee    комиссия исходного перевода (её отправитель получает обратно)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID recordReversal(UUID transferId, String currency, BigDecimal amount, BigDecimal fee,
                               UUID fromAccountId, UUID creditTransactionId,
                               UUID toAccountId, UUID debitTransactionId) {
        if (fee == null || fee.signum() < 0) {
            throw new IllegalArgumentException("Fee must not be negative");
        }
        LedgerJournal original = journals.findByTransferId(transferId)
                .orElseThrow(() -> new IllegalStateException("Transfer " + transferId + " has no ledger journal"));
        Instant now = now();
        em.flush();
        LedgerJournal journal = journals.save(LedgerJournal.reversal(original.getId(), now));
        em.flush();
        entries.save(LedgerEntry.client(journal.getId(), toAccountId, debitTransactionId, currency,
                EntryDirection.DEBIT, amount, now));
        entries.save(LedgerEntry.client(journal.getId(), fromAccountId, creditTransactionId, currency,
                EntryDirection.CREDIT, amount.add(fee), now));
        if (fee.signum() > 0) {
            entries.save(LedgerEntry.system(journal.getId(), SystemAccount.FEES, currency,
                    EntryDirection.DEBIT, fee, now));
        }
        incrementAfterCommit(reversals);
        return journal.getId();
    }

    /**
     * Счётчик увеличивается только после коммита: отложенный триггер БД может отклонить журнал при commit,
     * и тогда комиссии или возврата фактически не было. Без транзакции (в тестах) считаем сразу.
     */
    private static void incrementAfterCommit(Counter counter) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    counter.increment();
                }
            });
        } else {
            counter.increment();
        }
    }

    /** PostgreSQL хранит микросекунды; усечение делает значение в памяти равным значению в БД. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
