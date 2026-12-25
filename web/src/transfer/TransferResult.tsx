import { Button } from '@mantine/core';
import { Link } from 'react-router';
import { formatMoney, isPositiveAmount } from '../lib/money';
import { paths } from '../routes/paths';
import { describeFailureReason } from './transferErrors';
import classes from './TransferResult.module.css';

interface TransferResultProps {
  transfer: {
    status: 'PENDING' | 'COMPLETED' | 'FAILED' | 'REVERSED';
    amount: string;
    currency: string;
    fee?: string | null;
    failureReason?: string | null;
  };
  /** Почта получателя: имён в API пока нет. */
  email: string;
  onAgain: () => void;
}

const TITLES = {
  COMPLETED: 'Перевод выполнен',
  PENDING: 'Перевод в обработке',
  FAILED: 'Перевод не выполнен',
  REVERSED: 'Перевод возвращён',
} as const;

/** Итог отправки. Статус PENDING здесь не обновляется сам: опрос добавляется в задаче 2.13. */
export function TransferResult({ transfer, email, onAgain }: TransferResultProps) {
  const { status, amount, currency, fee, failureReason } = transfer;
  return (
    <>
      <div
        className={
          status === 'FAILED' ? `${classes.card ?? ''} ${classes.cardBad ?? ''}` : classes.card
        }
        role="status"
      >
        <h2 className={status === 'FAILED' ? classes.titleBad : classes.title}>{TITLES[status]}</h2>
        <span className={classes.amount}>{formatMoney(amount, currency)}</span>
        <span className={classes.muted}>{email}</span>
        {status === 'FAILED' ? (
          <p className={classes.text}>{describeFailureReason(failureReason)} Деньги не списаны.</p>
        ) : null}
        {status === 'PENDING' ? (
          <p className={classes.text}>
            Мы ещё не получили ответ. Результат придёт в уведомлениях. Отправлять перевод повторно
            не нужно.
          </p>
        ) : null}
        {status === 'COMPLETED' && fee != null ? (
          <span className={classes.muted}>
            {isPositiveAmount(fee) ? `Комиссия ${formatMoney(fee, currency)}` : 'Без комиссии'}
          </span>
        ) : null}
      </div>
      {status === 'PENDING' ? (
        <Button component={Link} to={paths.history} size="lg">
          К истории операций
        </Button>
      ) : (
        <Button component={Link} to={paths.home} size="lg">
          Готово
        </Button>
      )}
      <Button size="lg" variant="default" onClick={onAgain}>
        {status === 'FAILED' ? 'Изменить и повторить' : 'Ещё перевод'}
      </Button>
    </>
  );
}
