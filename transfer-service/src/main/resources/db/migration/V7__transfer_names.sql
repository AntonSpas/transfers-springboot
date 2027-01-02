-- Сокращённые имена сторон перевода («Анна П.»), как их вернул account-service. NULL у переводов в обработке,
-- у отказов не из-за нехватки средств, у пользователей без имени и у переводов, проведённых до этой миграции.
ALTER TABLE transfers
    ADD COLUMN from_owner_name VARCHAR(60),
    ADD COLUMN to_owner_name   VARCHAR(60);
