import type { TransferListItem } from '../api/transfers';
import { formatDay, formatTime } from '../lib/dates';
import { shortFailureReason } from '../transfer/transferErrors';
import classes from './TransferList.module.css';
import { STATUS_LABELS, transferAmount, transferTitle } from './transferRows';

interface TransferListProps {
  items: readonly TransferListItem[];
  ownIds: ReadonlySet<string>;
}

const when = (item: TransferListItem) =>
  `${formatDay(item.createdAt)}, ${formatTime(item.createdAt)}`;

function Badge({ status }: { status: TransferListItem['status'] }) {
  return (
    <span className={classes.badge} data-status={status}>
      {STATUS_LABELS[status]}
    </span>
  );
}

function Amount({ item, ownIds }: { item: TransferListItem; ownIds: ReadonlySet<string> }) {
  const { text, tone } = transferAmount(item, ownIds);
  return (
    <span className={classes.amount} data-tone={tone}>
      {text}
    </span>
  );
}

function Reason({ item }: { item: TransferListItem }) {
  return item.status === 'FAILED' && item.direction === 'OUTGOING' ? (
    <span className={classes.reason}>{shortFailureReason(item.failureReason)}</span>
  ) : null;
}

/** Телефон и планшет: карточки, как в макете. */
export function TransferCards({ items, ownIds }: TransferListProps) {
  return (
    <ul className={classes.cards}>
      {items.map((item) => (
        <li key={item.id} className={classes.card}>
          <span className={classes.text}>
            <span className={classes.title}>{transferTitle(item, ownIds)}</span>
            <span className={classes.date}>{when(item)}</span>
            <Reason item={item} />
            <Badge status={item.status} />
          </span>
          <Amount item={item} ownIds={ownIds} />
        </li>
      ))}
    </ul>
  );
}

/** Десктоп: таблица «Контрагент, Дата, Статус, Сумма». */
export function TransferTable({ items, ownIds }: TransferListProps) {
  return (
    <div className={classes.tableCard}>
      <table className={classes.table}>
        <thead>
          <tr>
            <th scope="col">Контрагент</th>
            <th scope="col">Дата</th>
            <th scope="col">Статус</th>
            <th scope="col" className={classes.right}>
              Сумма
            </th>
          </tr>
        </thead>
        <tbody>
          {items.map((item) => (
            <tr key={item.id}>
              <td>
                <span className={classes.text}>
                  <span className={classes.title}>{transferTitle(item, ownIds)}</span>
                  <Reason item={item} />
                </span>
              </td>
              <td className={classes.date}>{when(item)}</td>
              <td>
                <Badge status={item.status} />
              </td>
              <td className={classes.right}>
                <Amount item={item} ownIds={ownIds} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
