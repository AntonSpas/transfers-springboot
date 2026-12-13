package io.moneyflow.transfer.transfer;

import io.moneyflow.transfer.client.AccountReversalClient;
import io.moneyflow.transfer.client.ReversalCallResult;
import io.moneyflow.transfer.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Сценарий {@code POST /transfers/{id}/reversal}. Класс не транзакционный: вызов account-service идёт вне транзакций,
 * статус меняется в короткой транзакции с блокировкой строки (как в {@link TransferProcessor}).
 *
 * <p>Порядок:
 * <ol>
 *   <li>Перевод должен существовать (404) и принадлежать пользователю (403), как для {@code GET}.</li>
 *   <li>{@code REVERSED}: повтор, возвращается тот же перевод без обращения к account-service ({@code performed = false}).
 *       Любой статус кроме {@code COMPLETED}: 409 {@code TRANSFER_NOT_REVERSIBLE}.</li>
 *   <li>account-service возвращает деньги. Он идемпотентен по {@code transferId}, поэтому повтор после сбоя безопасен.
 *       Отказ (нет денег у получателя, окно прошло) это 409 с кодом account-service, перевод остаётся
 *       {@code COMPLETED}, автоматического повтора нет. Недоступность это 503, ответ с ошибкой конфигурации это 502.</li>
 *   <li>Короткая транзакция: {@code COMPLETED → REVERSED}. Если сбой случился между шагами 3 и 4, деньги уже
 *       возвращены, а статус ещё {@code COMPLETED}: повтор запроса получит от account-service сохранённый результат
 *       и довершит переход.</li>
 * </ol>
 * Одновременные запросы одного перевода в рамках экземпляра выстраиваются в очередь ({@link KeyedLock}), второй видит
 * {@code REVERSED}. Между экземплярами дубль вызова безвреден, а статус ставится под {@code FOR UPDATE} один раз.
 */
@Service
public class TransferReversalService {

    private static final Logger log = LoggerFactory.getLogger(TransferReversalService.class);

    private final TransferRepository repository;
    private final AccountReversalClient accountClient;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final KeyedLock locks = new KeyedLock();

    public TransferReversalService(TransferRepository repository, AccountReversalClient accountClient,
                                   OutboxWriter outbox, PlatformTransactionManager transactionManager, Clock clock) {
        this.repository = repository;
        this.accountClient = accountClient;
        this.outbox = outbox;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * @throws TransferNotFoundException         перевода нет
     * @throws TransferAccessDeniedException     перевод чужой
     * @throws TransferNotReversibleException    перевод не в статусе COMPLETED
     * @throws ReversalRefusedException          account-service отказал (нет денег у получателя, окно прошло)
     * @throws AccountServiceUnavailableException account-service не ответил определённо
     * @throws UpstreamErrorException            account-service ответил так, что это ошибка конфигурации или рассинхрон
     * @throws IllegalStateException             вызвано внутри транзакции
     */
    public ReversalResult reverse(UUID transferId, UUID userId) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("TransferReversalService.reverse must be called outside a transaction: "
                    + "the account-service call must not hold a database connection");
        }
        return locks.withLock(transferId, () -> reverseExclusively(transferId, userId));
    }

    private ReversalResult reverseExclusively(UUID transferId, UUID userId) {
        Transfer transfer = repository.findById(transferId).orElseThrow(TransferNotFoundException::new);
        if (!transfer.getInitiatorId().equals(userId)) {
            throw new TransferAccessDeniedException();
        }
        if (transfer.getStatus() == TransferStatus.REVERSED) {
            return new ReversalResult(transfer, false);
        }
        if (transfer.getStatus() != TransferStatus.COMPLETED) {
            throw new TransferNotReversibleException(transfer.getStatus());
        }

        ReversalCallResult call = accountClient.reverse(transferId, transfer.getInitiatorId());
        return switch (call) {
            case ReversalCallResult.Completed completed -> markReversed(transferId, completed.result().toOwnerId());
            case ReversalCallResult.Rejected rejected -> throw new ReversalRefusedException(rejected.code());
            case ReversalCallResult.Unavailable unavailable -> throw new AccountServiceUnavailableException();
            case ReversalCallResult.UpstreamError error -> throw new UpstreamErrorException();
        };
    }

    /**
     * Короткая транзакция: блокировка строки и переход {@code COMPLETED → REVERSED}. Событие {@code TransferReversed}
     * пишется в outbox в этой же транзакции и только если переход произошёл именно здесь: откат отменяет и статус,
     * и событие, а второй обработчик (повтор, другой экземпляр) события не пишет. Так на возврат приходится
     * ровно одно событие.
     *
     * @param toOwnerId владелец счёта зачисления исходного перевода из ответа account-service (кого уведомить)
     */
    private ReversalResult markReversed(UUID transferId, UUID toOwnerId) {
        return Objects.requireNonNull(tx.execute(status -> {
            Transfer locked = repository.findByIdForUpdate(transferId)
                    .orElseThrow(() -> new IllegalStateException("Transfer not found: " + transferId));
            Instant now = now();
            boolean applied = locked.reverse(now);
            if (applied) {
                outbox.writeTransferReversed(locked, toOwnerId, now);
            }
            if (!applied && locked.getStatus() != TransferStatus.REVERSED) {
                // account-service вернул деньги, а перевод не COMPLETED: такого быть не должно, нужно расследование
                log.error("Transfer {} is {} but account-service has reversed it; keeping the stored status",
                        transferId, locked.getStatus());
            }
            return new ReversalResult(locked, applied);
        }));
    }

    /** PostgreSQL хранит микросекунды: обрезаем, чтобы ответ клиенту совпадал с тем, что потом прочитает GET. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
