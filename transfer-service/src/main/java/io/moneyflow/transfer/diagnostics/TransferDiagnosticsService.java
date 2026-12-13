package io.moneyflow.transfer.diagnostics;

import io.moneyflow.transfer.outbox.OutboxRepository;
import io.moneyflow.transfer.transfer.Transfer;
import io.moneyflow.transfer.transfer.TransferNotFoundException;
import io.moneyflow.transfer.transfer.TransferRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
class TransferDiagnosticsService {

    private final TransferRepository transfers;
    private final OutboxRepository outbox;

    TransferDiagnosticsService(TransferRepository transfers, OutboxRepository outbox) {
        this.transfers = transfers;
        this.outbox = outbox;
    }

    /**
     * REPEATABLE_READ: перевод и события читаются из одного снимка. Иначе смена статуса между двумя запросами
     * дала бы, например, статус PENDING вместе с событием TransferCompleted, и диагноз вышел бы ложным.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    TransferDiagnosticsResponse find(UUID id) {
        Transfer transfer = transfers.findById(id).orElseThrow(TransferNotFoundException::new);
        return TransferDiagnosticsResponse.from(transfer, outbox.findByAggregateIdOrderByCreatedAtAscIdAsc(id));
    }
}
