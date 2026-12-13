package io.moneyflow.account.transfer;

import io.moneyflow.account.account.Account;
import io.moneyflow.account.account.AccountAccessDeniedException;
import io.moneyflow.account.account.AccountNotFoundException;
import io.moneyflow.account.account.AccountRepository;
import io.moneyflow.account.audit.AuditActions;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.cache.BalanceCache;
import io.moneyflow.account.ledger.LedgerService;
import io.moneyflow.account.transaction.AccountTransaction;
import io.moneyflow.account.transaction.AccountTransactionRepository;
import io.moneyflow.account.transaction.TransactionType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Возврат выполненного перевода: деньги идут обратно по тем же счетам, в той же валюте, одной локальной транзакцией.
 * Получатель возвращает сумму перевода, отправитель получает её вместе с комиссией (комиссия возвращается целиком,
 * системный счёт {@code FEES} дебетуется на её сумму). Овердрафта нет: если у получателя не хватает денег, возврат
 * отклоняется (409) и ничего не меняется.
 *
 * <p>Порядок действий:
 * <ol>
 *   <li>Проводки перевода читаются без блокировки (они неизменяемы): отсюда берутся счета. Нет проводок: 404.</li>
 *   <li>Оба счёта блокируются одним запросом в порядке id, так же как в {@link TransferService}: возврат и обычные
 *       переводы тех же счетов не могут взаимно заблокироваться.</li>
 *   <li>Инициатор должен быть владельцем счёта отправителя (403), проверка под блокировкой.</li>
 *   <li>Проводки возврата ищутся после блокировки: второй одновременный возврат дождётся первого и увидит его
 *       проводки. Повтор возвращает сохранённый результат без движения денег; на 500 из-за
 *       UNIQUE (transfer_id, type) дело не доходит.</li>
 *   <li>Остаток получателя проверяется под блокировкой, поэтому результат проверки не устареет до списания.</li>
 * </ol>
 * Возврат допустим в течение {@code app.reversal.window} после перевода (409 позже). Окно проверяется после повтора:
 * уже сделанный возврат отдаётся и по истечении окна. Время берётся из {@link Clock}.
 */
@Service
public class TransferReversalService {

    private final AccountRepository accounts;
    private final AccountTransactionRepository transactions;
    private final AuditService audit;
    private final LedgerService ledger;
    private final BalanceCache balanceCache;
    private final ReversalProperties properties;
    private final Clock clock;

    public TransferReversalService(AccountRepository accounts, AccountTransactionRepository transactions,
                                   AuditService audit, LedgerService ledger, BalanceCache balanceCache,
                                   ReversalProperties properties, Clock clock) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.audit = audit;
        this.ledger = ledger;
        this.balanceCache = balanceCache;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public ReversalOutcome reverse(UUID transferId, UUID initiatorId) {
        List<AccountTransaction> original = transactions.findByTransferId(transferId);
        AccountTransaction sent = find(original, TransactionType.TRANSFER_DEBIT);
        AccountTransaction received = find(original, TransactionType.TRANSFER_CREDIT);
        if (sent == null && received == null) {
            throw new TransferNotFoundException(transferId);
        }
        if (sent == null || received == null) {
            // Списание и зачисление пишутся в одной транзакции, половинчатого состояния быть не должно.
            throw new IllegalStateException("Transfer " + transferId + " has incomplete postings");
        }
        UUID fromAccountId = sent.getAccountId();
        UUID toAccountId = received.getAccountId();

        Map<UUID, Account> locked = accounts.findAllByIdForUpdate(List.of(fromAccountId, toAccountId)).stream()
                .collect(Collectors.toMap(Account::getId, Function.identity()));
        Account from = requireAccount(locked, fromAccountId);
        Account to = requireAccount(locked, toAccountId);
        if (!from.getOwnerId().equals(initiatorId)) {
            throw new AccountAccessDeniedException();
        }

        List<AccountTransaction> all = transactions.findByTransferId(transferId);
        AccountTransaction reversalDebit = find(all, TransactionType.REVERSAL_DEBIT);
        AccountTransaction reversalCredit = find(all, TransactionType.REVERSAL_CREDIT);
        if (reversalDebit != null || reversalCredit != null) {
            if (reversalDebit == null || reversalCredit == null) {
                throw new IllegalStateException("Reversal of transfer " + transferId + " has incomplete postings");
            }
            return new ReversalOutcome(reversalDebit, reversalCredit, true, from.getOwnerId(), to.getOwnerId(),
                    from.getCurrency());
        }

        // Окно считается от проводки списания (она пишется в момент перевода, на секунды раньше COMPLETED в transfer-service).
        Instant deadline = sent.getCreatedAt().plus(properties.window());
        if (clock.instant().isAfter(deadline)) {
            throw new ReversalWindowExpiredException(transferId, properties.window());
        }

        BigDecimal amount = received.getAmount();
        BigDecimal total = sent.getAmount();
        BigDecimal fee = total.subtract(amount);
        if (fee.signum() < 0) {
            throw new IllegalStateException("Transfer " + transferId + " debits less than it credits");
        }
        if (to.getBalance().compareTo(amount) < 0) {
            throw new ReversalInsufficientFundsException(toAccountId);
        }

        to.debit(amount);
        from.credit(total);
        AccountTransaction debit = transactions.save(
                AccountTransaction.reversalDebit(to.getId(), amount, to.getBalance(), transferId));
        AccountTransaction credit = transactions.save(
                AccountTransaction.reversalCredit(from.getId(), total, from.getBalance(), transferId));
        ledger.recordReversal(transferId, from.getCurrency(), amount, fee,
                from.getId(), credit.getId(), to.getId(), debit.getId());
        balanceCache.storeAfterCommit(from, to);

        audit.record(initiatorId, AuditActions.REVERSAL, "TRANSFER", transferId,
                Map.of("fromAccountId", fromAccountId.toString(),
                        "toAccountId", toAccountId.toString(),
                        "amount", amount.toPlainString(),
                        "fee", fee.toPlainString(),
                        "currency", from.getCurrency()));
        return new ReversalOutcome(debit, credit, false, from.getOwnerId(), to.getOwnerId(), from.getCurrency());
    }

    private static Account requireAccount(Map<UUID, Account> locked, UUID id) {
        Account account = locked.get(id);
        if (account == null) {
            throw new AccountNotFoundException(id);
        }
        return account;
    }

    private static AccountTransaction find(List<AccountTransaction> list, TransactionType type) {
        return list.stream().filter(t -> t.getType() == type).findFirst().orElse(null);
    }
}
