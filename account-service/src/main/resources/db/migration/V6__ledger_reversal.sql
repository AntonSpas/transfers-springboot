-- account_db: возврат перевода (reversal) в ledger и в account_transactions
-- Flyway: account-service/src/main/resources/db/migration/
--
-- Возврат — отдельный журнал вида REVERSAL со ссылкой на журнал исходного перевода; исходный журнал не меняется
-- (ledger только добавляет). Записи возврата обратны записям исходного журнала: DEBIT получателя на сумму перевода,
-- CREDIT отправителя на сумму вместе с комиссией, DEBIT системного FEES на комиссию. Один перевод возвращается
-- не более одного раза. Проводки возврата в account_transactions — REVERSAL_DEBIT (получатель) и REVERSAL_CREDIT
-- (отправитель), обе с transfer_id исходного перевода; UNIQUE (transfer_id, type) из V1 даёт один возврат и тут.
-- Существующие данные допустимы без переноса: расширяются только списки значений.

-- --------------------------------------------------------------- ledger_journals
ALTER TABLE ledger_journals DROP CONSTRAINT chk_ledger_journals_kind;
ALTER TABLE ledger_journals ADD CONSTRAINT chk_ledger_journals_kind
    CHECK (kind IN ('DEPOSIT', 'TRANSFER', 'REVERSAL'));

-- transfer_id остаётся только у журнала перевода (chk_ledger_journals_transfer_id и uq_ledger_journals_transfer
-- из V4 не меняются); возврат связан с переводом через исходный журнал.
ALTER TABLE ledger_journals ADD COLUMN reverses_journal_id UUID REFERENCES ledger_journals (id);
ALTER TABLE ledger_journals ADD CONSTRAINT chk_ledger_journals_reverses
    CHECK ((kind = 'REVERSAL') = (reverses_journal_id IS NOT NULL));
ALTER TABLE ledger_journals ADD CONSTRAINT uq_ledger_journals_reverses UNIQUE (reverses_journal_id);

-- ------------------------------------------------------------ account_transactions
ALTER TABLE account_transactions DROP CONSTRAINT chk_acc_tx_type;
ALTER TABLE account_transactions ADD CONSTRAINT chk_acc_tx_type
    CHECK (type IN ('DEPOSIT', 'TRANSFER_DEBIT', 'TRANSFER_CREDIT', 'REVERSAL_DEBIT', 'REVERSAL_CREDIT'));
ALTER TABLE account_transactions DROP CONSTRAINT chk_acc_tx_transfer_id;
ALTER TABLE account_transactions ADD CONSTRAINT chk_acc_tx_transfer_id
    CHECK ((type IN ('TRANSFER_DEBIT', 'TRANSFER_CREDIT', 'REVERSAL_DEBIT', 'REVERSAL_CREDIT')) = (transfer_id IS NOT NULL));

-- ------------------------------------------------------- правила журнала при commit
-- Функция заменяется целиком (V5 не редактируется); триггеры те же. К правилам V5 добавлено:
--   возврат — журнал отменяет журнал вида TRANSFER, и его записи ровно обратны записям того журнала
--   (те же счета и валюта, противоположное направление, та же сумма). Из этого следуют и баланс, и состав
--   системных записей возврата.
CREATE OR REPLACE FUNCTION check_ledger_journal_balanced() RETURNS trigger AS $$
DECLARE
    jid        UUID;
    jkind      VARCHAR(10);
    orig       UUID;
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

    SELECT kind, reverses_journal_id INTO jkind, orig FROM ledger_journals WHERE id = jid;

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
    IF jkind = 'REVERSAL' THEN
        IF NOT EXISTS (SELECT 1 FROM ledger_journals WHERE id = orig AND kind = 'TRANSFER') THEN
            RAISE EXCEPTION 'Reversal journal % must reverse a transfer journal', jid
                USING ERRCODE = 'check_violation';
        END IF;
        IF EXISTS (
            (SELECT account_id, system_account, currency,
                    CASE direction WHEN 'DEBIT' THEN 'CREDIT' ELSE 'DEBIT' END, amount
               FROM ledger_entries WHERE journal_id = orig
             EXCEPT ALL
             SELECT account_id, system_account, currency, direction, amount
               FROM ledger_entries WHERE journal_id = jid)
            UNION ALL
            (SELECT account_id, system_account, currency, direction, amount
               FROM ledger_entries WHERE journal_id = jid
             EXCEPT ALL
             SELECT account_id, system_account, currency,
                    CASE direction WHEN 'DEBIT' THEN 'CREDIT' ELSE 'DEBIT' END, amount
               FROM ledger_entries WHERE journal_id = orig)
        ) THEN
            RAISE EXCEPTION 'Reversal journal % must contain exactly the inverse entries of journal %', jid, orig
                USING ERRCODE = 'check_violation';
        END IF;
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;
