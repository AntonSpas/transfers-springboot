-- До какого момента перевод можно вернуть, как его посчитал account-service при проведении. NULL у переводов,
-- не дошедших до COMPLETED, и у проведённых до этой миграции.
ALTER TABLE transfers ADD COLUMN reversible_until TIMESTAMPTZ;
