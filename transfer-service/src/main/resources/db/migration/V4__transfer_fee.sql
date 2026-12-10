-- transfer_db: комиссия за перевод
-- Flyway: transfer-service/src/main/resources/db/migration/
--
-- Комиссию считает account-service и отдаёт в ответе на внутренний перевод. Здесь она хранится, потому что
-- GET /transfers/{id} и повтор запроса по Idempotency-Key читают перевод из этой базы, а не из account-service.
-- Заполняется при переходе PENDING -> COMPLETED; у PENDING и FAILED комиссия 0 (с клиента ничего не списано).
-- Старые переводы получают 0: комиссий тогда не было, перенос данных не нужен.

ALTER TABLE transfers ADD COLUMN fee NUMERIC(19, 4) NOT NULL DEFAULT 0;
ALTER TABLE transfers ADD CONSTRAINT chk_transfers_fee CHECK (fee >= 0);
