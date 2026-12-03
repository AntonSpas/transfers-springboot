-- account_db: двойная запись (журналы и записи ledger)
-- Flyway: account-service/src/main/resources/db/migration/
--
-- accounts.balance остаётся материализованным значением, account_transactions и публичное API не меняются.
-- Ledger пишется в той же транзакции, что и изменение баланса. Баланс клиента = Σ CREDIT − Σ DEBIT по его записям.
-- У системного счёта строки в accounts нет: иначе все пополнения выстроились бы в очередь на одной блокировке.

-- Нужен как цель составного внешнего ключа: запись ledger не может иметь валюту, отличную от валюты счёта.
ALTER TABLE accounts ADD CONSTRAINT uq_accounts_id_currency UNIQUE (id, currency);

-- ------------------------------------------------------------ ledger_journals
CREATE TABLE ledger_journals (
    id          UUID        PRIMARY KEY,
    kind        VARCHAR(10) NOT NULL,
    transfer_id UUID,                                      -- id перевода из transfer_db (без FK: другая БД)
    created_at  TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_ledger_journals_kind        CHECK (kind IN ('DEPOSIT', 'TRANSFER')),
    CONSTRAINT chk_ledger_journals_transfer_id CHECK ((kind = 'TRANSFER') = (transfer_id IS NOT NULL)),
    -- Один журнал на перевод: NULL у пополнений в UNIQUE считаются разными и не конфликтуют.
    CONSTRAINT uq_ledger_journals_transfer     UNIQUE (transfer_id)
);

-- ------------------------------------------------------------- ledger_entries
CREATE TABLE ledger_entries (
    id                     UUID           PRIMARY KEY,
    journal_id             UUID           NOT NULL REFERENCES ledger_journals (id),
    account_id             UUID,
    system_account         VARCHAR(30),
    account_transaction_id UUID           UNIQUE REFERENCES account_transactions (id),
    currency               CHAR(3)        NOT NULL REFERENCES currencies (code),
    direction              VARCHAR(6)     NOT NULL,
    amount                 NUMERIC(19, 4) NOT NULL,
    created_at             TIMESTAMPTZ    NOT NULL,
    CONSTRAINT chk_ledger_entries_direction      CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT chk_ledger_entries_amount         CHECK (amount > 0),
    CONSTRAINT chk_ledger_entries_system_account CHECK (system_account IN ('EXTERNAL_FUNDING')),
    -- Ровно одно из двух: клиентский счёт или системный.
    CONSTRAINT chk_ledger_entries_one_account    CHECK ((account_id IS NULL) <> (system_account IS NULL)),
    -- Проводка account_transactions есть только у клиентской записи.
    CONSTRAINT chk_ledger_entries_system_no_tx   CHECK (system_account IS NULL OR account_transaction_id IS NULL),
    -- MATCH SIMPLE: при account_id = NULL (системная запись) ключ не проверяется.
    CONSTRAINT fk_ledger_entries_account_currency
        FOREIGN KEY (account_id, currency) REFERENCES accounts (id, currency)
);
CREATE INDEX idx_ledger_entries_journal ON ledger_entries (journal_id);
CREATE INDEX idx_ledger_entries_account ON ledger_entries (account_id) WHERE account_id IS NOT NULL;

-- ------------------------------------------------------------ только добавление
CREATE TRIGGER trg_ledger_journals_append_only
    BEFORE UPDATE OR DELETE ON ledger_journals
    FOR EACH ROW EXECUTE FUNCTION forbid_modification();

CREATE TRIGGER trg_ledger_entries_append_only
    BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION forbid_modification();

-- ------------------------------------------------- перенос существующих данных
-- Неполный перевод (нет одной из проводок, разные суммы или валюты счетов) нельзя молча превратить в журнал:
-- миграция останавливается, данные нужно разобрать вручную. Flyway откатывает всю миграцию.
DO $$
DECLARE
    bad RECORD;
BEGIN
    SELECT t.transfer_id,
           count(*) AS n,
           count(*) FILTER (WHERE t.type = 'TRANSFER_DEBIT')  AS debits,
           count(*) FILTER (WHERE t.type = 'TRANSFER_CREDIT') AS credits,
           count(DISTINCT t.amount)   AS amounts,
           count(DISTINCT a.currency) AS currencies
      INTO bad
      FROM account_transactions t
      JOIN accounts a ON a.id = t.account_id
     WHERE t.transfer_id IS NOT NULL
     GROUP BY t.transfer_id
    HAVING count(*) FILTER (WHERE t.type = 'TRANSFER_DEBIT') <> 1
        OR count(*) FILTER (WHERE t.type = 'TRANSFER_CREDIT') <> 1
        OR count(DISTINCT t.amount) <> 1
        OR count(DISTINCT a.currency) <> 1
     LIMIT 1;
    IF FOUND THEN
        RAISE EXCEPTION 'V4 ledger migration stopped: transfer % is incomplete or inconsistent (debits=%, credits=%, distinct amounts=%, distinct currencies=%)',
            bad.transfer_id, bad.debits, bad.credits, bad.amounts, bad.currencies;
    END IF;
END $$;

-- Журналы пополнений: идентификатор журнала заводим заранее, чтобы связать с ним записи.
CREATE TEMPORARY TABLE mig_deposit_journal AS
SELECT t.id AS tx_id, gen_random_uuid() AS journal_id
  FROM account_transactions t
 WHERE t.type = 'DEPOSIT';

INSERT INTO ledger_journals (id, kind, transfer_id, created_at)
SELECT m.journal_id, 'DEPOSIT', NULL, t.created_at
  FROM mig_deposit_journal m
  JOIN account_transactions t ON t.id = m.tx_id;

INSERT INTO ledger_entries (id, journal_id, account_id, system_account, account_transaction_id, currency, direction, amount, created_at)
SELECT gen_random_uuid(), m.journal_id, NULL, 'EXTERNAL_FUNDING', NULL, a.currency, 'DEBIT', t.amount, t.created_at
  FROM mig_deposit_journal m
  JOIN account_transactions t ON t.id = m.tx_id
  JOIN accounts a ON a.id = t.account_id;

INSERT INTO ledger_entries (id, journal_id, account_id, system_account, account_transaction_id, currency, direction, amount, created_at)
SELECT gen_random_uuid(), m.journal_id, t.account_id, NULL, t.id, a.currency, 'CREDIT', t.amount, t.created_at
  FROM mig_deposit_journal m
  JOIN account_transactions t ON t.id = m.tx_id
  JOIN accounts a ON a.id = t.account_id;

DROP TABLE mig_deposit_journal;

-- Журналы переводов: по одному на transfer_id.
INSERT INTO ledger_journals (id, kind, transfer_id, created_at)
SELECT gen_random_uuid(), 'TRANSFER', t.transfer_id, min(t.created_at)
  FROM account_transactions t
 WHERE t.transfer_id IS NOT NULL
 GROUP BY t.transfer_id;

INSERT INTO ledger_entries (id, journal_id, account_id, system_account, account_transaction_id, currency, direction, amount, created_at)
SELECT gen_random_uuid(), j.id, t.account_id, NULL, t.id, a.currency,
       CASE t.type WHEN 'TRANSFER_DEBIT' THEN 'DEBIT' ELSE 'CREDIT' END,
       t.amount, t.created_at
  FROM account_transactions t
  JOIN ledger_journals j ON j.transfer_id = t.transfer_id
  JOIN accounts a ON a.id = t.account_id
 WHERE t.transfer_id IS NOT NULL;

-- ------------------------------------------------------ баланс журнала при commit
-- Создаётся ПОСЛЕ переноса данных: иначе очередь отложенных событий хранила бы по записи на каждую строку переноса.
-- Проверка выполняется в конце транзакции: внутри неё записи журнала добавляются по одной.
CREATE FUNCTION check_ledger_journal_balanced() RETURNS trigger AS $$
DECLARE
    jid     UUID;
    jkind   VARCHAR(10);
    bad     RECORD;
    n_total INT;
    n_sys   INT;
BEGIN
    IF TG_TABLE_NAME = 'ledger_journals' THEN
        jid := NEW.id;
    ELSE
        jid := NEW.journal_id;
    END IF;

    SELECT kind INTO jkind FROM ledger_journals WHERE id = jid;

    SELECT count(*), count(*) FILTER (WHERE system_account IS NOT NULL)
      INTO n_total, n_sys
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

    -- Пополнение: одна системная запись DEBIT; перевод: только клиентские записи.
    IF jkind = 'DEPOSIT' AND (n_sys <> 1 OR EXISTS (
            SELECT 1 FROM ledger_entries WHERE journal_id = jid AND system_account IS NOT NULL AND direction <> 'DEBIT')) THEN
        RAISE EXCEPTION 'Deposit journal % must contain exactly one DEBIT of a system account', jid
            USING ERRCODE = 'check_violation';
    END IF;
    IF jkind = 'TRANSFER' AND n_sys <> 0 THEN
        RAISE EXCEPTION 'Transfer journal % must not contain system account entries', jid
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_ledger_entries_balanced
    AFTER INSERT ON ledger_entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_ledger_journal_balanced();

-- Журнал без записей тоже недопустим.
CREATE CONSTRAINT TRIGGER trg_ledger_journals_balanced
    AFTER INSERT ON ledger_journals
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_ledger_journal_balanced();
