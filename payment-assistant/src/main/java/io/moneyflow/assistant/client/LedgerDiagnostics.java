package io.moneyflow.assistant.client;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Ответ account-service: журнал перевода и, если был, журнал возврата. Пустой список — журналов нет. */
public record LedgerDiagnostics(UUID transferId, List<Journal> journals) {

    public LedgerDiagnostics {
        Objects.requireNonNull(transferId, "transferId");
        journals = List.copyOf(journals);
    }

    public record Journal(
            UUID id,
            String kind,
            UUID reversesJournalId,
            Instant createdAt,
            List<Entry> entries
    ) {

        public Journal {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(kind, "kind");
            entries = List.copyOf(entries);
        }
    }

    /** Заполнено одно из двух: {@code accountId} или {@code systemAccount}. */
    public record Entry(
            UUID id,
            UUID accountId,
            String systemAccount,
            String direction,
            BigDecimal amount,
            String currency
    ) {

        public Entry {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(amount, "amount");
        }
    }
}
