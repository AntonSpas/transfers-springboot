package io.moneyflow.account.transfer;

import io.moneyflow.account.account.Account;
import io.moneyflow.account.account.AccountAccessDeniedException;
import io.moneyflow.account.account.AccountNotFoundException;
import io.moneyflow.account.account.AccountRepository;
import io.moneyflow.account.account.Currency;
import io.moneyflow.account.account.CurrencyRepository;
import io.moneyflow.account.account.UnsupportedCurrencyException;
import io.moneyflow.account.audit.AuditActions;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.cache.BalanceCache;
import io.moneyflow.account.fee.TransferFeeCalculator;
import io.moneyflow.account.ledger.LedgerService;
import io.moneyflow.account.transaction.AccountTransaction;
import io.moneyflow.account.transaction.AccountTransactionRepository;
import io.moneyflow.account.transaction.TransactionType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class TransferService {

    private final AccountRepository accounts;
    private final AccountTransactionRepository transactions;
    private final AuditService audit;
    private final CurrencyRepository currencies;
    private final LedgerService ledger;
    private final BalanceCache balanceCache;
    private final TransferFeeCalculator fees;

    public TransferService(AccountRepository accounts, AccountTransactionRepository transactions,
                           AuditService audit, CurrencyRepository currencies, LedgerService ledger,
                           BalanceCache balanceCache, TransferFeeCalculator fees) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.audit = audit;
        this.currencies = currencies;
        this.ledger = ledger;
        this.balanceCache = balanceCache;
        this.fees = fees;
    }

    /**
     * Атомарный перевод: списание, зачисление, две проводки и запись аудита выполняются
     * в одной локальной транзакции (решение №5), поэтому распределённые транзакции не нужны.
     * Комиссию платит отправитель сверх суммы: списывается {@code amount + fee}, получатель получает {@code amount},
     * комиссия уходит в ledger на системный счёт {@code FEES}.
     *
     * <p>Порядок действий важен:
     * <ol>
     *   <li>Оба счёта блокируются одним запросом в порядке id (защита от deadlock встречных переводов).</li>
     *   <li>Счёт-источник должен существовать (404) и принадлежать {@code initiatorId} (403, решение №17).
     *       Владелец проверяется под блокировкой и раньше всего остального: посторонний не узнаёт ни про
     *       счёт-получатель, ни про валюты, ни про то, выполнялся ли такой transferId.</li>
     *   <li>Счёт-получатель должен существовать (404); зачислять можно на счёт любого пользователя.</li>
     *   <li>Проверка «этот transferId уже выполнен» делается <b>после</b> блокировки. Если два одинаковых
     *       вызова придут одновременно, второй дождётся первого и увидит его проводки, а не упрётся
     *       в UNIQUE (transfer_id, type) с ошибкой 500.</li>
     *   <li>Повтор возвращает сохранённый результат без повторного движения денег (идемпотентность, решение №4).
     *       Если параметры повтора отличаются, это 409.</li>
     *   <li>Точность суммы по валюте (422) проверяется после идемпотентности (повтор уже выполненного перевода
     *       получает сохранённый результат) и до баланса.</li>
     *   <li>Комиссия считается один раз, здесь; повтор берёт её из сохранённых проводок.</li>
     *   <li>Баланс (с учётом комиссии) проверяется уже под блокировкой, поэтому результат проверки не устареет
     *       до списания.</li>
     * </ol>
     * В аудит пишется {@code initiatorId}; владельцы обоих счетов возвращаются для notification-service.
     */
    @Transactional
    public TransferOutcome transfer(UUID transferId, UUID initiatorId, UUID fromAccountId, UUID toAccountId,
                                    BigDecimal amount, String currency) {
        if (fromAccountId.equals(toAccountId)) {
            throw new SameAccountTransferException();
        }
        BigDecimal normalized = amount.setScale(4, RoundingMode.UNNECESSARY);

        Map<UUID, Account> locked = accounts.findAllByIdForUpdate(List.of(fromAccountId, toAccountId)).stream()
                .collect(Collectors.toMap(Account::getId, Function.identity()));
        Account from = requireAccount(locked, fromAccountId);
        if (!from.getOwnerId().equals(initiatorId)) {
            throw new AccountAccessDeniedException();
        }
        Account to = requireAccount(locked, toAccountId);

        // Валюта счёта неизменна, поэтому эти проверки безопасны и для повторного вызова.
        if (!from.getCurrency().equals(to.getCurrency())) {
            throw new CurrencyMismatchException("Accounts have different currencies: "
                    + from.getCurrency() + " and " + to.getCurrency());
        }
        if (!from.getCurrency().equals(currency)) {
            throw new CurrencyMismatchException("Transfer currency " + currency
                    + " does not match account currency " + from.getCurrency());
        }

        List<AccountTransaction> existing = transactions.findByTransferId(transferId);
        if (!existing.isEmpty()) {
            TransferResult replayed = replay(existing, transferId, fromAccountId, toAccountId, normalized);
            return new TransferOutcome(replayed, from.getOwnerId(), to.getOwnerId());
        }

        Currency accountCurrency = currencies.findById(from.getCurrency())
                .orElseThrow(() -> new UnsupportedCurrencyException(from.getCurrency()));
        accountCurrency.requirePrecision(normalized);

        BigDecimal fee = fees.fee(normalized, accountCurrency.getCode(), accountCurrency.getMinorUnits());
        BigDecimal total = normalized.add(fee);
        if (from.getBalance().compareTo(total) < 0) {
            throw new InsufficientFundsException(fromAccountId, to.getOwnerId());
        }

        from.debit(total);
        to.credit(normalized);
        AccountTransaction debit = transactions.save(
                AccountTransaction.transferDebit(from.getId(), total, from.getBalance(), transferId));
        AccountTransaction credit = transactions.save(
                AccountTransaction.transferCredit(to.getId(), normalized, to.getBalance(), transferId));
        ledger.recordTransfer(transferId, currency, normalized, fee,
                from.getId(), debit.getId(), to.getId(), credit.getId());
        // новые значения обоих счетов для кэша баланса записываются после коммита (повтор и откат ничего не пишут)
        balanceCache.storeAfterCommit(from, to);

        audit.record(initiatorId, AuditActions.TRANSFER, "TRANSFER", transferId,
                Map.of("fromAccountId", fromAccountId.toString(),
                        "toAccountId", toAccountId.toString(),
                        "amount", normalized.toPlainString(),
                        "fee", fee.toPlainString(),
                        "currency", currency));
        return new TransferOutcome(new TransferResult(debit, credit, false), from.getOwnerId(), to.getOwnerId());
    }

    private static Account requireAccount(Map<UUID, Account> locked, UUID id) {
        Account account = locked.get(id);
        if (account == null) {
            throw new AccountNotFoundException(id);
        }
        return account;
    }

    private static TransferResult replay(List<AccountTransaction> existing, UUID transferId,
                                         UUID fromAccountId, UUID toAccountId, BigDecimal amount) {
        AccountTransaction debit = find(existing, TransactionType.TRANSFER_DEBIT);
        AccountTransaction credit = find(existing, TransactionType.TRANSFER_CREDIT);
        if (debit == null || credit == null) {
            // Дебет и кредит пишутся в одной транзакции, половинчатого состояния быть не должно.
            throw new IllegalStateException("Transfer " + transferId + " has incomplete postings");
        }
        // Сумма перевода — это зачисление; списание больше него на комиссию (её читает TransferResult.fee()).
        if (debit.getAmount().compareTo(credit.getAmount()) < 0) {
            throw new IllegalStateException("Transfer " + transferId + " debits less than it credits");
        }
        if (!debit.getAccountId().equals(fromAccountId)
                || !credit.getAccountId().equals(toAccountId)
                || credit.getAmount().compareTo(amount) != 0) {
            throw new TransferConflictException(transferId);
        }
        return new TransferResult(debit, credit, true);
    }

    private static AccountTransaction find(List<AccountTransaction> list, TransactionType type) {
        return list.stream().filter(t -> t.getType() == type).findFirst().orElse(null);
    }
}
