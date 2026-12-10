-- transfer_db: возврат перевода (статус REVERSED)
-- Flyway: transfer-service/src/main/resources/db/migration/
--
-- Новый финальный статус REVERSED: в него переводится только COMPLETED, один раз. Время возврата хранится
-- в reversed_at и заполнено ровно у REVERSED. Старые строки допустимы без переноса данных.

ALTER TABLE transfers DROP CONSTRAINT chk_transfers_status;
ALTER TABLE transfers ADD CONSTRAINT chk_transfers_status
    CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED', 'REVERSED'));

ALTER TABLE transfers ADD COLUMN reversed_at TIMESTAMPTZ;
ALTER TABLE transfers ADD CONSTRAINT chk_transfers_reversed
    CHECK ((status = 'REVERSED') = (reversed_at IS NOT NULL));
