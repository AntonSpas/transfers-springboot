import { Button } from '@mantine/core';
import { Link } from 'react-router';
import type { Transfer } from '../api/transfers';
import { formatMoney, isPositiveAmount } from '../lib/money';
import { paths } from '../routes/paths';
import { describeFailureReason } from './transferErrors';
import classes from './TransferResult.module.css';
import { useTransferStatus } from './useTransferStatus';

interface TransferResultProps {
  /** Ответ на отправку. Если перевод в обработке, дальше статус обновляется сам. */
  transfer: Transfer;
  email: string;
  /** Имя из поиска получателя: пока перевод в обработке, в самом переводе имени ещё нет. */
  name: string | undefined;
  onAgain: (status: Transfer['status']) => void;
  /** Кнопка «Готово» ведёт на главную, поэтому на самой главной она не нужна. */
  showDone?: boolean;
}

const TITLES = {
  COMPLETED: 'Перевод выполнен',
  PENDING: 'Перевод в обработке',
  FAILED: 'Перевод не выполнен',
  REVERSED: 'Перевод возвращён',
} as const;

/** Итог отправки. */
export function TransferResult({
  transfer: sent,
  email,
  name,
  onAgain,
  showDone = true,
}: TransferResultProps) {
  const { transfer, gaveUp, checkFailed } = useTransferStatus(sent);
  const { status, amount, currency, fee, failureReason } = transfer;
  const recipientName = transfer.recipientName ?? name;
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
        <span className={classes.muted}>
          {recipientName === undefined ? email : `${recipientName} · ${email}`}
        </span>
        {status === 'FAILED' ? (
          <p className={classes.text}>{describeFailureReason(failureReason)} Деньги не списаны.</p>
        ) : null}
        {status === 'PENDING' ? (
          <p className={classes.text}>
            {gaveUp
              ? 'Обработка идёт дольше обычного. Результат придёт уведомлением.'
              : 'Мы ещё не получили ответ. Статус обновится сам, а результат придёт в уведомлениях.'}{' '}
            Отправлять перевод повторно не нужно.
          </p>
        ) : null}
        {checkFailed && !gaveUp ? (
          <p className={classes.muted}>Не получается проверить статус, пробуем ещё.</p>
        ) : null}
        {status === 'COMPLETED' && fee != null ? (
          <span className={classes.muted}>
            {isPositiveAmount(fee) ? `Комиссия ${formatMoney(fee, currency)}` : 'Без комиссии'}
          </span>
        ) : null}
      </div>
      {status === 'PENDING' ? (
        <Button component={Link} to={`${paths.history}?tab=transfers`} size="lg">
          К списку переводов
        </Button>
      ) : showDone ? (
        <Button component={Link} to={paths.home} size="lg">
          Готово
        </Button>
      ) : null}
      <Button
        size="lg"
        variant="default"
        onClick={() => {
          onAgain(status);
        }}
      >
        {status === 'FAILED' ? 'Изменить и повторить' : 'Ещё перевод'}
      </Button>
    </>
  );
}
