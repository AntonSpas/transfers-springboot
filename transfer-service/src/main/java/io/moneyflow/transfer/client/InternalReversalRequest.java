package io.moneyflow.transfer.client;

import java.util.UUID;

/** Тело {@code POST /internal/transfers/{transferId}/reversal} в account-service. */
public record InternalReversalRequest(UUID initiatorId) {
}
