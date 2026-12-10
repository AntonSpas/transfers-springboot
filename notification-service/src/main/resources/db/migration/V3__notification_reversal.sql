-- notification_db: уведомление о возврате перевода
-- Flyway: notification-service/src/main/resources/db/migration/
--
-- Новый тип уведомления TRANSFER_REVERSED (получателю: сумма перевода списана обратно). Меняется только список
-- допустимых типов; существующие строки допустимы, перенос данных не нужен.

ALTER TABLE notifications DROP CONSTRAINT chk_notifications_type;
ALTER TABLE notifications ADD CONSTRAINT chk_notifications_type
    CHECK (type IN ('TRANSFER_COMPLETED', 'TRANSFER_FAILED', 'TRANSFER_REVERSED'));
