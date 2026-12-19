-- transfer_db: владелец счёта зачисления (для входящих переводов в списке)
-- Flyway: transfer-service/src/main/resources/db/migration/
--
-- Раньше владелец получателя узнавался из ответа account-service при проведении и попадал только в событие.
-- Теперь он ещё и хранится: заполняется в той же транзакции, что и переход в COMPLETED, и остаётся при REVERSED.
-- У PENDING и FAILED перевода владельца нет. Строки, проведённые до миграции, остаются с NULL: как входящие они
-- не видны (данных для их восстановления в этой базе нет).

ALTER TABLE transfers ADD COLUMN to_owner_id UUID;   -- без FK: users в другой БД

ALTER TABLE transfers ADD CONSTRAINT chk_transfers_to_owner
    CHECK (to_owner_id IS NULL OR status IN ('COMPLETED', 'REVERSED'));

CREATE INDEX idx_transfers_to_owner_created ON transfers (to_owner_id, created_at DESC)
    WHERE to_owner_id IS NOT NULL;
