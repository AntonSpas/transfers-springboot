-- account_db: комиссии за перевод в ledger
-- Flyway: account-service/src/main/resources/db/migration/
--
-- Комиссия — отдельная запись журнала перевода: CREDIT системного счёта FEES на сумму комиссии.
-- Журнал перевода сбалансирован: DEBIT отправителя (сумма + комиссия) = CREDIT получателя (сумма) + CREDIT FEES.
-- Перевод без комиссии (нулевая ставка, комиссия округлилась до нуля) по-прежнему не содержит системных записей,
-- поэтому старые журналы остаются допустимыми и перенос данных не нужен.
-- Таблицы не меняются, кроме списка допустимых системных счетов; триггеры остаются прежними (меняется только функция).

-- ------------------------------------------------------------------ системные счета
ALTER TABLE ledger_entries DROP CONSTRAINT chk_ledger_entries_system_account;
ALTER TABLE ledger_entries ADD CONSTRAINT chk_ledger_entries_system_account
    CHECK (system_account IN ('EXTERNAL_FUNDING', 'FEES'));

-- ------------------------------------------------------- правила журнала при commit
-- Отложенные триггеры trg_ledger_entries_balanced и trg_ledger_journals_balanced вызывают эту функцию по имени,
-- поэтому достаточно заменить её тело. Баланс по валютам проверяется так же, как в V4; отличается проверка
-- системных записей:
--   пополнение — ровно одна системная запись, и это DEBIT EXTERNAL_FUNDING;
--   перевод    — ни одной системной записи или ровно одна, и это CREDIT FEES.
CREATE OR REPLACE FUNCTION check_ledger_journal_balanced() RETURNS trigger AS $$
DECLARE
    jid        UUID;
    jkind      VARCHAR(10);
    bad        RECORD;
    n_total    INT;
    n_sys      INT;
    n_funding  INT;
    n_fees     INT;
BEGIN
    IF TG_TABLE_NAME = 'ledger_journals' THEN
        jid := NEW.id;
    ELSE
        jid := NEW.journal_id;
    END IF;

    SELECT kind INTO jkind FROM ledger_journals WHERE id = jid;

    SELECT count(*),
           count(*) FILTER (WHERE system_account IS NOT NULL),
           count(*) FILTER (WHERE system_account = 'EXTERNAL_FUNDING' AND direction = 'DEBIT'),
           count(*) FILTER (WHERE system_account = 'FEES' AND direction = 'CREDIT')
      INTO n_total, n_sys, n_funding, n_fees
      FROM ledger_entries WHERE journal_id = jid;
    IF n_total = 0 THEN
        RAISE EXCEPTION 'Ledger journal % has no entries', jid USING ERRCODE = 'check_violation';
    END IF;

    -- Сумма DEBIT и CREDIT должна совпасть в каждой валюте.
    SELECT currency, sum(CASE direction WHEN 'CREDIT' THEN amount ELSE -amount END) AS diff
      INTO bad
      FROM ledger_entries
     WHERE journal_id = jid
     GROUP BY currency
    HAVING sum(CASE direction WHEN 'CREDIT' THEN amount ELSE -amount END) <> 0
     LIMIT 1;
    IF FOUND THEN
        RAISE EXCEPTION 'Ledger journal % is unbalanced in %: credit minus debit = %', jid, bad.currency, bad.diff
            USING ERRCODE = 'check_violation';
    END IF;

    IF jkind = 'DEPOSIT' AND (n_sys <> 1 OR n_funding <> 1) THEN
        RAISE EXCEPTION 'Deposit journal % must contain exactly one DEBIT of a system account', jid
            USING ERRCODE = 'check_violation';
    END IF;
    IF jkind = 'TRANSFER' AND (n_sys > 1 OR n_sys <> n_fees) THEN
        RAISE EXCEPTION 'Transfer journal % may contain only one system entry, a CREDIT of FEES', jid
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;
