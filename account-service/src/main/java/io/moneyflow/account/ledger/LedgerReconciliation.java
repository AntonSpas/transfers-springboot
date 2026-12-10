package io.moneyflow.account.ledger;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Сверка ledger с материализованными данными. Только читает и сообщает; ничего не исправляет.
 * <p>
 * Четыре проверки, каждая одним SQL-запросом:
 * <ol>
 *   <li>{@link Check#BALANCE}: {@code accounts.balance} каждого счёта равен Σ CREDIT − Σ DEBIT его записей;</li>
 *   <li>{@link Check#MISSING_ENTRY}: у каждой строки {@code account_transactions} есть запись ledger;</li>
 *   <li>{@link Check#UNBALANCED_JOURNAL}: каждый журнал непустой и сбалансирован в каждой валюте;</li>
 *   <li>{@link Check#REVERSAL}: каждый журнал {@code REVERSAL} отменяет журнал {@code TRANSFER} и содержит
 *       ровно его обратные записи (те же счета, системный счёт, валюта, сумма и противоположное направление).</li>
 * </ol>
 * Проверка возврата работает только по данным account-service: статус перевода ({@code COMPLETED} или
 * {@code REVERSED}) живёт в transfer-service и здесь недоступен. Что возврат ссылается именно на выполненный
 * перевод, обеспечивает transfer-service перед вызовом внутреннего API.
 * <p>
 * Все запросы выполняются в одной транзакции {@code REPEATABLE READ, READ ONLY}: балансы и записи читаются
 * из одного снимка, поэтому операция, которая завершилась во время сверки, не даёт ложного расхождения
 * (баланс и ledger меняются в одной транзакции и в снимок попадают вместе).
 * <p>
 * Метрики: {@code ledger.reconciliation.mismatches{check}} (число расхождений последней успешной сверки),
 * {@code ledger.reconciliation.last.success} (время последней успешной сверки, секунды Unix; до первой — NaN),
 * {@code ledger.reconciliation.runs{result}} и {@code ledger.reconciliation.duration{check}}.
 * В лог уходят только число расхождений и идентификаторы проверенных строк (счёт, проводка, журнал):
 * остатков и идентификаторов пользователей там нет.
 */
@Service
public class LedgerReconciliation {

    static final String MISMATCHES_METRIC = "ledger.reconciliation.mismatches";
    static final String LAST_SUCCESS_METRIC = "ledger.reconciliation.last.success";
    static final String RUNS_METRIC = "ledger.reconciliation.runs";
    static final String DURATION_METRIC = "ledger.reconciliation.duration";

    /** Сколько идентификаторов расхождений попадает в лог и в {@link Finding#sample()} при обычном проходе. */
    static final int LOG_SAMPLE_SIZE = 5;

    private static final Logger log = LoggerFactory.getLogger(LedgerReconciliation.class);

    /** Проверка: тег метрик и запрос, возвращающий (id, total) не более чем {@code limit} расходящихся строк. */
    public enum Check {
        BALANCE("balance", """
                select a.id, count(*) over () as total
                  from accounts a
                  left join (select account_id,
                                    sum(case direction when 'CREDIT' then amount else -amount end) as s
                               from ledger_entries
                              where account_id is not null
                              group by account_id) l on l.account_id = a.id
                 where a.balance <> coalesce(l.s, 0)
                 order by a.id
                 limit ?
                """),
        MISSING_ENTRY("missing_entry", """
                select t.id, count(*) over () as total
                  from account_transactions t
                 where not exists (select 1 from ledger_entries e where e.account_transaction_id = t.id)
                 order by t.id
                 limit ?
                """),
        UNBALANCED_JOURNAL("unbalanced_journal", """
                select j.id, count(*) over () as total
                  from ledger_journals j
                 where not exists (select 1 from ledger_entries e where e.journal_id = j.id)
                    or exists (select 1
                                 from ledger_entries e
                                where e.journal_id = j.id
                                group by e.currency
                               having sum(case e.direction when 'CREDIT' then e.amount else -e.amount end) <> 0)
                 order by j.id
                 limit ?
                """),
        REVERSAL("reversal", """
                select j.id, count(*) over () as total
                  from ledger_journals j
                 where j.kind = 'REVERSAL'
                   and (not exists (select 1
                                      from ledger_journals o
                                     where o.id = j.reverses_journal_id
                                       and o.kind = 'TRANSFER')
                        or exists (
                            (select account_id, system_account, currency,
                                    case direction when 'DEBIT' then 'CREDIT' else 'DEBIT' end, amount
                               from ledger_entries
                              where journal_id = j.reverses_journal_id
                             except all
                             select account_id, system_account, currency, direction, amount
                               from ledger_entries
                              where journal_id = j.id)
                            union all
                            (select account_id, system_account, currency, direction, amount
                               from ledger_entries
                              where journal_id = j.id
                             except all
                             select account_id, system_account, currency,
                                    case direction when 'DEBIT' then 'CREDIT' else 'DEBIT' end, amount
                               from ledger_entries
                              where journal_id = j.reverses_journal_id)
                        ))
                 order by j.id
                 limit ?
                """);

        final String tag;
        final String sql;

        Check(String tag, String sql) {
            this.tag = tag;
            this.sql = sql;
        }
    }

    /** Итог одной проверки: сколько расхождений всего и идентификаторы первых из них. */
    public record Finding(long count, List<UUID> sample) {
    }

    /** Итог прохода по всем проверкам. */
    public record Result(Map<Check, Finding> findings) {

        public Finding of(Check check) {
            return findings.get(check);
        }

        public long total() {
            return findings.values().stream().mapToLong(Finding::count).sum();
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate snapshot;
    private final Clock clock;
    private final MeterRegistry meters;
    private final Map<Check, AtomicLong> mismatches = new EnumMap<>(Check.class);
    private final Map<Check, Timer> timers = new EnumMap<>(Check.class);
    private final Counter successRuns;
    private final Counter failedRuns;
    /** Секунды Unix последней успешной сверки; NaN, пока успешной сверки не было. */
    private final AtomicReference<Double> lastSuccess = new AtomicReference<>(Double.NaN);

    public LedgerReconciliation(DataSource dataSource, PlatformTransactionManager transactionManager,
                                Clock clock, MeterRegistry meters) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.snapshot = new TransactionTemplate(transactionManager);
        // один снимок на все проверки; запись не нужна
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.snapshot.setReadOnly(true);
        this.clock = clock;
        this.meters = meters;
        for (Check check : Check.values()) {
            AtomicLong value = new AtomicLong();
            mismatches.put(check, value);
            Gauge.builder(MISMATCHES_METRIC, value, AtomicLong::doubleValue)
                    .tag("check", check.tag)
                    .description("Расхождения ledger, найденные последней успешной сверкой")
                    .register(meters);
            timers.put(check, Timer.builder(DURATION_METRIC)
                    .tag("check", check.tag)
                    .description("Длительность одной проверки сверки ledger")
                    .register(meters));
        }
        Gauge.builder(LAST_SUCCESS_METRIC, lastSuccess, AtomicReference::get)
                .baseUnit("seconds")
                .description("Время последней успешно завершённой сверки ledger (секунды Unix)")
                .register(meters);
        this.successRuns = Counter.builder(RUNS_METRIC).tag("result", "success")
                .description("Проходы сверки ledger").register(meters);
        this.failedRuns = Counter.builder(RUNS_METRIC).tag("result", "error")
                .description("Проходы сверки ledger").register(meters);
    }

    /**
     * Один проход: проверки, метрики, ERROR в лог при расхождениях. Исключение (например, база недоступна)
     * учитывается в {@code runs{result="error"}}, прежние значения метрик расхождений и время последнего успеха
     * не меняются, исключение пробрасывается вызывающему.
     */
    public Result runOnce() {
        Result result;
        try {
            result = inspect(LOG_SAMPLE_SIZE);
        } catch (RuntimeException e) {
            failedRuns.increment();
            throw e;
        }
        result.findings().forEach((check, finding) -> mismatches.get(check).set(finding.count()));
        lastSuccess.set(clock.millis() / 1000.0);
        successRuns.increment();
        if (result.total() > 0) {
            String counts = Arrays.stream(Check.values())
                    .map(check -> check.tag + "=" + result.of(check).count())
                    .collect(Collectors.joining(", "));
            String samples = Arrays.stream(Check.values())
                    .map(check -> check.tag + " " + result.of(check).sample())
                    .collect(Collectors.joining(", "));
            log.error("Ledger reconciliation found {} mismatches: {}; first ids: {}",
                    result.total(), counts, samples);
        } else {
            log.debug("Ledger reconciliation: no mismatches");
        }
        return result;
    }

    /**
     * Выполняет проверки в одном снимке, не трогая метрики расхождений и лог. Нужен тестам (с большим
     * {@code sampleLimit} они находят свои строки среди чужих) и {@link #runOnce()}.
     * Если вызван внутри уже открытой транзакции, присоединяется к ней и видит её изменения.
     */
    Result inspect(int sampleLimit) {
        Result result = snapshot.execute(status -> {
            Map<Check, Finding> findings = new EnumMap<>(Check.class);
            for (Check check : Check.values()) {
                long started = System.nanoTime();
                findings.put(check, find(check, sampleLimit));
                timers.get(check).record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
            }
            return new Result(findings);
        });
        if (result == null) {
            throw new IllegalStateException("Reconciliation transaction returned no result");
        }
        return result;
    }

    private Finding find(Check check, int limit) {
        List<UUID> ids = new ArrayList<>();
        long[] total = {0};
        jdbc.query(check.sql, rs -> {
            ids.add(rs.getObject("id", UUID.class));
            total[0] = rs.getLong("total");
        }, limit);
        return new Finding(total[0], List.copyOf(ids));
    }
}
