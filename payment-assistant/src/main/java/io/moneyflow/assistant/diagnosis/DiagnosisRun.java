package io.moneyflow.assistant.diagnosis;

import io.moneyflow.assistant.client.LedgerDiagnostics;
import io.moneyflow.assistant.client.NotificationDiagnostics;
import io.moneyflow.assistant.client.TransferDiagnostics;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Один разбор перевода: что запрошено, что получено и сколько раз модель вызывала инструменты. По этим данным
 * проверяется ответ модели. Три исхода запроса различаются: не запрашивали, получили (пусто тоже ответ),
 * сервис не ответил.
 */
public class DiagnosisRun {

    private final TransferDiagnostics transfer;
    private final Map<UUID, List<NotificationDiagnostics>> notifications = new HashMap<>();
    private final Set<UUID> failedNotifications = new HashSet<>();
    private LedgerDiagnostics ledger;
    private boolean ledgerFailed;
    private int toolCalls;

    public DiagnosisRun(TransferDiagnostics transfer) {
        this.transfer = Objects.requireNonNull(transfer, "transfer");
    }

    public TransferDiagnostics transfer() {
        return transfer;
    }

    /** Пусто, если журналы не получены: не запрашивали или account-service не ответил. */
    public synchronized Optional<LedgerDiagnostics> ledger() {
        return Optional.ofNullable(ledger);
    }

    public synchronized boolean ledgerFailed() {
        return ledgerFailed;
    }

    /** Пусто, если ответа нет. Пустой список внутри значит, что уведомления по событию нет. */
    public synchronized Optional<List<NotificationDiagnostics>> notifications(UUID eventId) {
        return Optional.ofNullable(notifications.get(eventId));
    }

    public synchronized boolean notificationsFailed(UUID eventId) {
        return failedNotifications.contains(eventId);
    }

    public synchronized int toolCalls() {
        return toolCalls;
    }

    synchronized void countToolCall() {
        toolCalls++;
    }

    synchronized void ledgerReceived(LedgerDiagnostics received) {
        ledger = received;
        ledgerFailed = false;
    }

    synchronized void ledgerUnavailable() {
        ledgerFailed = true;
    }

    synchronized void notificationsReceived(UUID eventId, List<NotificationDiagnostics> received) {
        notifications.put(eventId, List.copyOf(received));
        failedNotifications.remove(eventId);
    }

    synchronized void notificationsUnavailable(UUID eventId) {
        failedNotifications.add(eventId);
    }
}
