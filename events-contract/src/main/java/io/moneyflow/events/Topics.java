package io.moneyflow.events;

/** Имена топиков Kafka. Суффикс {@code v1} — версия контракта сообщений в топике. */
public final class Topics {

    /** События переводов: {@link TransferCompletedEvent}, {@link TransferFailedEvent},
     * {@link TransferReversedEvent}. */
    public static final String TRANSFER_EVENTS = "transfers.events.v1";

    /** Число партиций {@link #TRANSFER_EVENTS}: топик объявляют и отправитель, и получатель, значения должны совпадать. */
    public static final int TRANSFER_EVENTS_PARTITIONS = 3;

    private Topics() {
    }
}
