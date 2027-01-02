-- Имя и фамилия пользователя. Колонки допускают NULL: у пользователей, созданных раньше, имени нет.
-- Обязательность и допустимые символы проверяет приложение при регистрации.
ALTER TABLE users
    ADD COLUMN first_name VARCHAR(50),
    ADD COLUMN last_name  VARCHAR(50),
    ADD CONSTRAINT chk_users_name_pair CHECK ((first_name IS NULL) = (last_name IS NULL));
