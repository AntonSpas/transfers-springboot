import { Link } from 'react-router';
import type { TransferListItem } from '../api/transfers';
import { formatDay, formatTime } from '../lib/dates';
import { transferDetailsPath } from '../routes/paths';
import { shortFailureReason } from '../transfer/transferErrors';
import classes from './TransferList.module.css';
import { isNamedIncoming, STATUS_LABELS, transferAmount, transferTitle } from './transferRows';

interface TransferListProps {
  items: readonly TransferListItem[];
  ownIds: ReadonlySet<string>;
}

function when(item: TransferListItem, ownIds: ReadonlySet<string>): string {
  const date = `${formatDay(item.createdAt)}, ${formatTime(item.createdAt)}`;
  return isNamedIncoming(item, ownIds) ? `Входящий · ${date}` : date;
}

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

/**
 * Название строки. У исходящего это ссылка на детали, растянутая на всю строку. Входящий не открывается:
 * `GET /transfers/{id}` отдаёт перевод только отправителю.
 */
function Name({ item, ownIds }: { item: TransferListItem; ownIds: ReadonlySet<string> }) {
  const title = transferTitle(item, ownIds);
  return item.direction === 'INCOMING' ? (
    <span className={classes.title}>{title}</span>
  ) : (
    <Link
      to={transferDetailsPath(item.id)}
      className={`${classes.title ?? ''} ${classes.link ?? ''}`}
    >
      {title}
    </Link>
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
            <Name item={item} ownIds={ownIds} />
            <span className={classes.date}>{when(item, ownIds)}</span>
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
                  <Name item={item} ownIds={ownIds} />
                  <Reason item={item} />
                </span>
              </td>
              <td className={classes.date}>{when(item, ownIds)}</td>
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
