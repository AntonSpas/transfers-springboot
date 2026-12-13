package io.moneyflow.account.transfer;

import io.moneyflow.account.account.AccountAccessDeniedException;
import io.moneyflow.account.account.CurrencyRepository;
import io.moneyflow.account.audit.AuditActions;
import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.cache.BalanceCache;
import io.moneyflow.account.fee.FeeProperties;
import io.moneyflow.account.fee.TransferFeeCalculator;
import io.moneyflow.account.ledger.LedgerService;
import io.moneyflow.account.support.IntegrationTestBase;
import io.moneyflow.account.transaction.AccountTransactionRepository;
import io.moneyflow.account.transaction.TransactionType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Возврат перевода на уровне сервиса: деньги, проводки, ledger, повтор и отказы. Сам перевод делается
 * {@link TransferService}, собранным со ставкой 1 %, как в {@code TransferFeeTest}; возврат — настоящий бин.
 */
class TransferReversalServiceTest extends IntegrationTestBase {

    @Autowired
    AccountTransactionRepository transactions;
    @Autowired
    AuditService audit;
    @Autowired
    CurrencyRepository currencies;
    @Autowired
    LedgerService ledger;
    @Autowired
    BalanceCache balanceCache;
    @Autowired
    PlatformTransactionManager txManager;
    @Autowired
    TransferReversalService reversals;

    private TransferService service(String percent) {
        FeeProperties properties = new FeeProperties(new FeeProperties.Transfer(new BigDecimal(percent), Map.of()));
        return new TransferService(accounts, transactions, audit, currencies, ledger, balanceCache,
                new TransferFeeCalculator(properties));
    }

    private UUID transfer(String percent, UUID from, UUID to, String amount) {
        UUID transferId = UUID.randomUUID();
        new TransactionTemplate(txManager).executeWithoutResult(status ->
                service(percent).transfer(transferId, ownerOf(from), from, to, new BigDecimal(amount), "RUB"));
        return transferId;
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private BigDecimal ledgerSum(UUID account) {
        return jdbc.queryForObject("select coalesce(sum(case direction when 'CREDIT' then amount else -amount end), 0) "
                + "from ledger_entries where account_id = ?", BigDecimal.class, account);
    }

    private BigDecimal feesBalance() {
        return jdbc.queryForObject("select coalesce(sum(case direction when 'CREDIT' then amount else -amount end), 0) "
                + "from ledger_entries where system_account = 'FEES'", BigDecimal.class);
    }

    private int reversalRows(UUID transferId) {
        return count("select count(*) from account_transactions where transfer_id = ? and type like 'REVERSAL%'", transferId);
    }

    @Test
    void reversalWithFee_returnsMoneyAndFeeToSender() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "10");
        UUID transferId = transfer("1", from, to, "123.45");
        assertThat(balanceOf(from)).isEqualByComparingTo("875.32");
        assertThat(balanceOf(to)).isEqualByComparingTo("133.45");
        BigDecimal feesBefore = feesBalance();

        ReversalOutcome outcome = reversals.reverse(transferId, ownerOf(from));

        assertThat(outcome.replayed()).isFalse();
        assertThat(outcome.amount()).isEqualByComparingTo("123.45");
        assertThat(outcome.fee()).isEqualByComparingTo("1.23");
        assertThat(outcome.fromOwnerId()).isEqualTo(ownerOf(from));
        assertThat(outcome.toOwnerId()).isEqualTo(ownerOf(to));
        assertThat(balanceOf(from)).isEqualByComparingTo("1000");
        assertThat(balanceOf(to)).isEqualByComparingTo("10");

        assertThat(outcome.debit().getType()).isEqualTo(TransactionType.REVERSAL_DEBIT);
        assertThat(outcome.debit().getAccountId()).isEqualTo(to);
        assertThat(outcome.debit().getAmount()).isEqualByComparingTo("123.45");
        assertThat(outcome.debit().getBalanceAfter()).isEqualByComparingTo("10");
        assertThat(outcome.credit().getType()).isEqualTo(TransactionType.REVERSAL_CREDIT);
        assertThat(outcome.credit().getAccountId()).isEqualTo(from);
        assertThat(outcome.credit().getAmount()).isEqualByComparingTo("124.68");
        assertThat(outcome.credit().getBalanceAfter()).isEqualByComparingTo("1000");
        assertThat(outcome.debit().getTransferId()).isEqualTo(transferId);
        assertThat(outcome.credit().getTransferId()).isEqualTo(transferId);

        // ledger: отдельный журнал REVERSAL, ссылающийся на журнал перевода; комиссия FEES обнулилась
        Map<String, Object> journal = jdbc.queryForMap("select r.id, r.kind, r.transfer_id, r.reverses_journal_id, o.id as original_id "
                + "from ledger_journals o join ledger_journals r on r.reverses_journal_id = o.id where o.transfer_id = ?", transferId);
        assertThat(journal.get("kind")).isEqualTo("REVERSAL");
        assertThat(journal.get("transfer_id")).isNull();
        assertThat(journal.get("reverses_journal_id")).isEqualTo(journal.get("original_id"));
        assertThat(count("select count(*) from ledger_entries where journal_id = ?", journal.get("id"))).isEqualTo(3);
        assertThat(feesBalance()).isEqualByComparingTo(feesBefore.subtract(new BigDecimal("1.23")));
        assertThat(count("select count(*) from ledger_entries e join account_transactions t on t.id = e.account_transaction_id "
                + "where e.journal_id = ? and t.transfer_id = ?", journal.get("id"), transferId)).isEqualTo(2);

        // баланс каждого счёта равен сумме его записей ledger
        assertThat(ledgerSum(from)).isEqualByComparingTo(balanceOf(from));
        assertThat(ledgerSum(to)).isEqualByComparingTo(balanceOf(to));
        assertThat(countAudit(AuditActions.REVERSAL, transferId)).isEqualTo(1);
    }

    @Test
    void reversalWithoutFee_hasNoSystemEntry() {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer("0", from, to, "40.00");

        ReversalOutcome outcome = reversals.reverse(transferId, ownerOf(from));

        assertThat(outcome.fee()).isEqualByComparingTo("0");
        assertThat(outcome.credit().getAmount()).isEqualByComparingTo("40.00");
        assertThat(balanceOf(from)).isEqualByComparingTo("100");
        assertThat(balanceOf(to)).isEqualByComparingTo("0");
        assertThat(count("select count(*) from ledger_entries e join ledger_journals j on j.id = e.journal_id "
                + "join ledger_journals o on o.id = j.reverses_journal_id where o.transfer_id = ? "
                + "and e.system_account is not null", transferId)).isZero();
    }

    @Test
    void repeat_returnsSavedResultAndMovesNothing() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer("1", from, to, "200.00");
        ReversalOutcome first = reversals.reverse(transferId, ownerOf(from));
        long version = jdbc.queryForObject("select version from accounts where id = ?", Long.class, from);

        ReversalOutcome second = reversals.reverse(transferId, ownerOf(from));

        assertThat(second.replayed()).isTrue();
        assertThat(second.debit().getId()).isEqualTo(first.debit().getId());
        assertThat(second.credit().getId()).isEqualTo(first.credit().getId());
        assertThat(second.amount()).isEqualByComparingTo("200.00");
        assertThat(second.fee()).isEqualByComparingTo("2.00");
        assertThat(balanceOf(from)).isEqualByComparingTo("1000");
        assertThat(jdbc.queryForObject("select version from accounts where id = ?", Long.class, from)).isEqualTo(version);
        assertThat(reversalRows(transferId)).isEqualTo(2);
        assertThat(count("select count(*) from ledger_journals o join ledger_journals r on r.reverses_journal_id = o.id "
                + "where o.transfer_id = ?", transferId)).isEqualTo(1);
        assertThat(countAudit(AuditActions.REVERSAL, transferId)).isEqualTo(1);
    }

    @Test
    void recipientHasNotEnough_isRefusedWithConflict_andNothingMoves() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID third = newAccount("RUB", "0");
        UUID transferId = transfer("1", from, to, "100.00");
        transfer("0", to, third, "50.00");
        BigDecimal fromBalance = balanceOf(from);
        BigDecimal toBalance = balanceOf(to);

        assertThatThrownBy(() -> reversals.reverse(transferId, ownerOf(from)))
                .isInstanceOf(ReversalInsufficientFundsException.class)
                .satisfies(e -> assertThat(((ReversalInsufficientFundsException) e).getStatus().value()).isEqualTo(409));

        assertThat(balanceOf(from)).isEqualByComparingTo(fromBalance);
        assertThat(balanceOf(to)).isEqualByComparingTo(toBalance);
        assertThat(reversalRows(transferId)).isZero();
        assertThat(countAudit(AuditActions.REVERSAL, transferId)).isZero();
        assertThat(count("select count(*) from ledger_journals o join ledger_journals r on r.reverses_journal_id = o.id "
                + "where o.transfer_id = ?", transferId)).isZero();
    }

    @Test
    void recipientHasExactlyTheAmount_isAllowed() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer("1", from, to, "100.00");

        reversals.reverse(transferId, ownerOf(from));

        assertThat(balanceOf(to)).isEqualByComparingTo("0");
        assertThat(balanceOf(from)).isEqualByComparingTo("1000");
    }

    @Test
    void foreignInitiator_isForbidden_andNothingMoves() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer("1", from, to, "100.00");
        UUID recipientOwner = ownerOf(to);
        BigDecimal fromBalance = balanceOf(from);

        // возврат может инициировать только владелец счёта отправителя; получатель и посторонний не могут
        assertThatThrownBy(() -> reversals.reverse(transferId, recipientOwner))
                .isInstanceOf(AccountAccessDeniedException.class);
        assertThatThrownBy(() -> reversals.reverse(transferId, UUID.randomUUID()))
                .isInstanceOf(AccountAccessDeniedException.class);

        assertThat(balanceOf(from)).isEqualByComparingTo(fromBalance);
        assertThat(reversalRows(transferId)).isZero();
    }

    @Test
    void foreignInitiator_cannotSeeSavedReversal() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer("0", from, to, "10.00");
        reversals.reverse(transferId, ownerOf(from));

        assertThatThrownBy(() -> reversals.reverse(transferId, UUID.randomUUID()))
                .isInstanceOf(AccountAccessDeniedException.class);
    }

    @Test
    void unknownTransfer_isNotFound() {
        assertThatThrownBy(() -> reversals.reverse(UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(TransferNotFoundException.class)
                .satisfies(e -> assertThat(((TransferNotFoundException) e).getStatus().value()).isEqualTo(404));
    }

    @Test
    void transferRepeatAfterReversal_stillReturnsOriginalResult() {
        UUID from = newAccount("RUB", "1000");
        UUID to = newAccount("RUB", "0");
        UUID transferId = UUID.randomUUID();
        TransferService service = service("1");
        new TransactionTemplate(txManager).executeWithoutResult(status ->
                service.transfer(transferId, ownerOf(from), from, to, new BigDecimal("100.00"), "RUB"));
        reversals.reverse(transferId, ownerOf(from));

        TransferOutcome replay = new TransactionTemplate(txManager).execute(status ->
                service.transfer(transferId, ownerOf(from), from, to, new BigDecimal("100.00"), "RUB"));

        assertThat(replay.replayed()).isTrue();
        assertThat(replay.result().amount()).isEqualByComparingTo("100.00");
        assertThat(replay.result().fee()).isEqualByComparingTo("1.00");
        assertThat(balanceOf(from)).isEqualByComparingTo("1000");
    }

    @Test
    void historyListsBothReversalPostings() {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer("0", from, to, "30.00");
        reversals.reverse(transferId, ownerOf(from));

        List<String> types = jdbc.queryForList("select type from account_transactions where transfer_id = ? order by type",
                String.class, transferId);

        assertThat(types).containsExactly("REVERSAL_CREDIT", "REVERSAL_DEBIT", "TRANSFER_CREDIT", "TRANSFER_DEBIT");
    }
}
