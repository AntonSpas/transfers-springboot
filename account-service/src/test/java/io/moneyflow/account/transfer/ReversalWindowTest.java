package io.moneyflow.account.transfer;

import io.moneyflow.account.audit.AuditService;
import io.moneyflow.account.cache.BalanceCache;
import io.moneyflow.account.ledger.LedgerService;
import io.moneyflow.account.support.IntegrationTestBase;
import io.moneyflow.account.transaction.AccountTransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Окно возврата ({@code app.reversal.window}). Переводы делаются настоящим сервисом, а сервис возврата собирается
 * вручную с {@link Clock}, который стоит в нужном моменте после перевода; транзакцию открывает {@link TransactionTemplate}.
 */
class ReversalWindowTest extends IntegrationTestBase {

    @Autowired
    AccountTransactionRepository transactions;
    @Autowired
    AuditService audit;
    @Autowired
    LedgerService ledger;
    @Autowired
    BalanceCache balanceCache;
    @Autowired
    PlatformTransactionManager txManager;
    @Autowired
    TransferService transferService;
    @Autowired
    ReversalProperties properties;

    private TransferReversalService serviceAt(Instant now, Duration window) {
        return new TransferReversalService(accounts, transactions, audit, ledger, balanceCache,
                new ReversalProperties(window), Clock.fixed(now, ZoneOffset.UTC));
    }

    private ReversalOutcome reverse(TransferReversalService service, UUID transferId, UUID initiator) {
        return new TransactionTemplate(txManager).execute(status -> service.reverse(transferId, initiator));
    }

    private UUID transfer(UUID from, UUID to, String amount) {
        UUID transferId = UUID.randomUUID();
        new TransactionTemplate(txManager).executeWithoutResult(status ->
                transferService.transfer(transferId, ownerOf(from), from, to, new BigDecimal(amount), "RUB"));
        return transferId;
    }

    private Instant debitTime(UUID transferId) {
        return transactions.findByTransferId(transferId).stream()
                .filter(t -> t.getType().name().equals("TRANSFER_DEBIT")).findFirst().orElseThrow().getCreatedAt();
    }

    @Test
    void defaultWindowIs24Hours() {
        assertThat(properties.window()).isEqualTo(Duration.ofHours(24));
    }

    @Test
    void insideWindow_isAllowed_atTheEdgeIncluded() {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer(from, to, "10");

        ReversalOutcome outcome = reverse(serviceAt(debitTime(transferId).plus(Duration.ofHours(24)), Duration.ofHours(24)),
                transferId, ownerOf(from));

        assertThat(outcome.replayed()).isFalse();
        assertThat(balanceOf(from)).isEqualByComparingTo("100");
    }

    @Test
    void afterWindow_isRefusedWithConflict_andChangesNothing() {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer(from, to, "10");
        Instant late = debitTime(transferId).plus(Duration.ofHours(24)).plusMillis(1);

        assertThatThrownBy(() -> reverse(serviceAt(late, Duration.ofHours(24)), transferId, ownerOf(from)))
                .isInstanceOf(ReversalWindowExpiredException.class)
                .satisfies(e -> {
                    assertThat(((ReversalWindowExpiredException) e).getStatus().value()).isEqualTo(409);
                    assertThat(((ReversalWindowExpiredException) e).getCode()).isEqualTo("REVERSAL_WINDOW_EXPIRED");
                });

        assertThat(balanceOf(from)).isEqualByComparingTo("90");
        assertThat(balanceOf(to)).isEqualByComparingTo("10");
        assertThat(countAudit("REVERSAL", transferId)).isZero();
    }

    @Test
    void windowIsConfigurable() {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer(from, to, "10");
        Instant twoHoursLater = debitTime(transferId).plus(Duration.ofHours(2));

        assertThatThrownBy(() -> reverse(serviceAt(twoHoursLater, Duration.ofHours(1)), transferId, ownerOf(from)))
                .isInstanceOf(ReversalWindowExpiredException.class);
        assertThat(reverse(serviceAt(twoHoursLater, Duration.ofHours(3)), transferId, ownerOf(from)).replayed()).isFalse();
    }

    @Test
    void repeatAfterWindow_stillReturnsSavedReversal() {
        UUID from = newAccount("RUB", "100");
        UUID to = newAccount("RUB", "0");
        UUID transferId = transfer(from, to, "10");
        Instant start = debitTime(transferId);
        ReversalOutcome first = reverse(serviceAt(start.plusSeconds(60), Duration.ofHours(24)), transferId, ownerOf(from));

        ReversalOutcome again = reverse(serviceAt(start.plus(Duration.ofDays(30)), Duration.ofHours(24)),
                transferId, ownerOf(from));

        assertThat(again.replayed()).isTrue();
        assertThat(again.debit().getId()).isEqualTo(first.debit().getId());
    }

    @Test
    void windowMustBePositive() {
        assertThatThrownBy(() -> new ReversalProperties(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReversalProperties(Duration.ofHours(-1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReversalProperties(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void bindsFromConfiguration_withDefault() {
        Binder empty = new Binder(new MapConfigurationPropertySource(Map.of()));
        Binder set = new Binder(new MapConfigurationPropertySource(Map.of("app.reversal.window", "90m")));

        assertThat(empty.bindOrCreate("app.reversal", ReversalProperties.class).window()).isEqualTo(Duration.ofHours(24));
        assertThat(set.bindOrCreate("app.reversal", ReversalProperties.class).window()).isEqualTo(Duration.ofMinutes(90));
    }
}
