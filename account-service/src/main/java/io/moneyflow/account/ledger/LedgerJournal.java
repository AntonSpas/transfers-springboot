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
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

/**
 * Журнал: одна денежная операция (пополнение или перевод), состоящая из записей {@link LedgerEntry}.
 * Идентификатор задаёт приложение, поэтому сущность реализует {@link Persistable}: иначе {@code save}
 * сделал бы лишний SELECT. Таблица только для добавления (триггер БД).
 */
@Entity
@Immutable
@Table(name = "ledger_journals")
public class LedgerJournal implements Persistable<UUID> {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private JournalKind kind;

    @Column(name = "transfer_id")
    private UUID transferId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Transient
    private boolean newEntity = true;

    protected LedgerJournal() {
    }

    private LedgerJournal(UUID id, JournalKind kind, UUID transferId, Instant createdAt) {
        this.id = id;
        this.kind = kind;
        this.transferId = transferId;
        this.createdAt = createdAt;
    }

    static LedgerJournal deposit(Instant createdAt) {
        return new LedgerJournal(UUID.randomUUID(), JournalKind.DEPOSIT, null, createdAt);
    }

    static LedgerJournal transfer(UUID transferId, Instant createdAt) {
        return new LedgerJournal(UUID.randomUUID(), JournalKind.TRANSFER, transferId, createdAt);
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

    public JournalKind getKind() {
        return kind;
    }

    public UUID getTransferId() {
        return transferId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
