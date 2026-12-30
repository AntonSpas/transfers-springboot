import { Button, Stack, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { Link, useParams } from 'react-router';
import { accountLabels } from '../accounts/accountLabels';
import { accountsQueryOptions } from '../api/accounts';
import { describeApiError } from '../api/errorMessages';
import { ApiError } from '../api/errors';
import { requestTransferById, transferQueryKey, type Transfer } from '../api/transfers';
import { STATUS_LABELS } from '../history/transferRows';
import { Chevron } from '../layout/Chevron';
import { formatDay, formatTime } from '../lib/dates';
import { addAmounts, formatMoney } from '../lib/money';
import { paths } from '../routes/paths';
import { ReversalAction } from '../transfer/ReversalAction';
import { describeFailureReason } from '../transfer/transferErrors';
import classes from './TransferDetailsPage.module.css';

const PENDING_REFRESH_MS = 5000;

const when = (iso: string) => `${formatDay(iso)}, ${formatTime(iso)}`;

function Details({ transfer }: { transfer: Transfer }) {
  const accounts = useQuery(accountsQueryOptions);
  const labels = accountLabels(accounts.data ?? []);
  const account = (id: string) => labels.get(id) ?? `Счёт ·${id.slice(-4)}`;
  // Перевод себе подписывается названием своего счёта, а не своим же именем.
  const recipient =
    labels.get(transfer.toAccountId) ?? transfer.recipientName ?? account(transfer.toAccountId);
  const { status, amount, currency, fee } = transfer;
  // Списано только то, что действительно ушло со счёта (при возврате ушло и вернулось).
  const debitedFee = status === 'COMPLETED' || status === 'REVERSED' ? fee : undefined;

  const rows: [name: string, value: string][] = [
    ['Кому', recipient],
    ['Со счёта', account(transfer.fromAccountId)],
    ['Дата', when(transfer.createdAt)],
  ];
  if (debitedFee != null) {
    rows.push(['Комиссия', formatMoney(debitedFee, currency)]);
    const total = addAmounts(amount, debitedFee);
    if (total !== undefined) {
      rows.push(['Списано', formatMoney(total, currency)]);
    }
  }
  if (transfer.reversedAt) {
    rows.push(['Возвращён', when(transfer.reversedAt)]);
  }

  return (
    <>
      <div className={classes.summary}>
        <span className={classes.muted}>Перевод</span>
        <span className={classes.amount}>{formatMoney(amount, currency)}</span>
        <span className={classes.badge} data-status={status}>
          {STATUS_LABELS[status]}
        </span>
        {status === 'FAILED' ? (
          <p className={classes.note}>
            {describeFailureReason(transfer.failureReason)} Деньги не списаны.
          </p>
        ) : null}
        {status === 'PENDING' ? (
          <p className={classes.note}>
            Статус обновится сам. Отправлять перевод повторно не нужно.
          </p>
        ) : null}
        {status === 'REVERSED' ? (
          <p className={classes.note}>Деньги вместе с комиссией вернулись на ваш счёт.</p>
        ) : null}
      </div>
      <dl className={classes.rows}>
        {rows.map(([name, value]) => (
          <div key={name} className={classes.row}>
            <dt>{name}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
      <ReversalAction transfer={transfer} />
    </>
  );
}

/** Детали своего (исходящего) перевода и его возврат. */
export function TransferDetailsPage() {
  const { transferId = '' } = useParams();
  const transfer = useQuery({
    queryKey: transferQueryKey(transferId),
    queryFn: ({ signal }) => requestTransferById(transferId, signal),
    refetchInterval: ({ state }) => (state.data?.status === 'PENDING' ? PENDING_REFRESH_MS : false),
  });

  let body;
  if (transfer.isPending) {
    body = <div role="status" aria-label="Загрузка перевода" className={classes.skeleton} />;
  } else if (transfer.data === undefined) {
    const missing =
      transfer.error instanceof ApiError && [400, 403, 404].includes(transfer.error.status);
    body = (
      <div role="alert" className={classes.problem}>
        <p>{missing ? 'Перевод не найден или недоступен.' : describeApiError(transfer.error)}</p>
        {missing ? null : (
          <Button
            variant="default"
            loading={transfer.isFetching}
            onClick={() => {
              void transfer.refetch();
            }}
          >
            Повторить
          </Button>
        )}
      </div>
    );
  } else {
    body = <Details transfer={transfer.data} />;
  }

  return (
    <Stack gap="lg" maw={480}>
      <div className={classes.heading}>
        <Link
          to={`${paths.history}?tab=transfers`}
          className={classes.back}
          aria-label="К списку переводов"
        >
          <Chevron direction="left" />
        </Link>
        <Title order={1}>Детали перевода</Title>
      </div>
      {body}
    </Stack>
  );
}
