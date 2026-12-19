-- notification_db: уведомление отправителю об успешном переводе
-- Flyway: notification-service/src/main/resources/db/migration/
--
-- Об успехе теперь уведомляются двое: получатель (TRANSFER_COMPLETED) и отправитель (TRANSFER_SENT) по одному событию,
-- поэтому уникальность «одно событие, одно уведомление» сужается до «одно событие, одно уведомление на пользователя».
-- Повторная доставка по-прежнему не создаёт дублей. Существующие строки (по одной на событие) новому ограничению
-- удовлетворяют, перенос данных не нужен. Индекс нового ограничения начинается с source_event_id, поэтому поиск по
-- событию (диагностика) по-прежнему идёт по индексу.

ALTER TABLE notifications DROP CONSTRAINT uq_notifications_source_event;
ALTER TABLE notifications ADD CONSTRAINT uq_notifications_source_event_user UNIQUE (source_event_id, user_id);

ALTER TABLE notifications DROP CONSTRAINT chk_notifications_type;
ALTER TABLE notifications ADD CONSTRAINT chk_notifications_type
    CHECK (type IN ('TRANSFER_COMPLETED', 'TRANSFER_FAILED', 'TRANSFER_REVERSED', 'TRANSFER_SENT'));
