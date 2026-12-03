package io.moneyflow.account.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Запись журнала по одному счёту: либо клиентскому ({@code accountId}), либо системному ({@code systemAccount}).
 * Таблица только для добавления (триггер БД).
 */
@Entity
@Immutable
@Table(name = "ledger_entries")
public class LedgerEntry implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "journal_id", nullable = false)
    private UUID journalId;

    @Column(name = "account_id")
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "system_account", length = 30)
    private SystemAccount systemAccount;

    @Column(name = "account_transaction_id")
    private UUID accountTransactionId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 6)
    private EntryDirection direction;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Transient
    private boolean newEntity = true;

    protected LedgerEntry() {
    }

    private LedgerEntry(UUID journalId, UUID accountId, SystemAccount systemAccount, UUID accountTransactionId,
                        String currency, EntryDirection direction, BigDecimal amount, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.journalId = journalId;
        this.accountId = accountId;
        this.systemAccount = systemAccount;
        this.accountTransactionId = accountTransactionId;
        this.currency = currency;
        this.direction = direction;
        this.amount = amount;
        this.createdAt = createdAt;
    }

    static LedgerEntry client(UUID journalId, UUID accountId, UUID accountTransactionId, String currency,
                              EntryDirection direction, BigDecimal amount, Instant createdAt) {
        return new LedgerEntry(journalId, accountId, null, accountTransactionId, currency, direction, amount, createdAt);
    }

    static LedgerEntry system(UUID journalId, SystemAccount account, String currency,
                              EntryDirection direction, BigDecimal amount, Instant createdAt) {
        return new LedgerEntry(journalId, null, account, null, currency, direction, amount, createdAt);
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.newEntity = false;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    @Override
    public UUID getId() {
        return id;
    }

    public UUID getJournalId() {
        return journalId;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public SystemAccount getSystemAccount() {
        return systemAccount;
    }

    public UUID getAccountTransactionId() {
        return accountTransactionId;
    }

    public String getCurrency() {
        return currency;
    }

    public EntryDirection getDirection() {
        return direction;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
