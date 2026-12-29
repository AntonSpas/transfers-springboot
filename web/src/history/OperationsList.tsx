import { Link } from 'react-router';
import { formatDay, formatTime } from '../lib/dates';
import { formatMoney } from '../lib/money';
import { transferDetailsPath } from '../routes/paths';
import classes from './OperationsList.module.css';
import {
  groupByDay,
  isIncoming,
  openableTransferId,
  operationTitle,
  signedAmount,
  type Operation,
} from './operations';

interface OperationsProps {
  operations: readonly Operation[];
  currency: string;
}

/** Склеивает имена классов (у CSS-модулей тип `string | undefined`). */
function classNames(...names: (string | undefined | false)[]): string {
  return names.filter(Boolean).join(' ');
}

function amountClass(operation: Operation): string {
  return classNames(classes.amount, isIncoming(operation.type) && classes.incoming);
}

/** Название операции; если по ней есть что открыть, это ссылка на перевод. */
function Name({ operation }: { operation: Operation }) {
  const title = operationTitle(operation.type);
  const transferId = openableTransferId(operation);
  return transferId === undefined ? (
    title
  ) : (
    <Link to={transferDetailsPath(transferId)} className={classes.link}>
      {title}
    </Link>
  );
}

/** Телефон и планшет: строки по дням, как в макете. */
export function OperationsList({ operations, currency }: OperationsProps) {
  return (
    <div className={classes.days}>
      {groupByDay(operations).map((group) => (
        <section key={group.day} aria-label={group.day}>
          <h3 className={classes.day}>{group.day}</h3>
          <ul className={classes.list}>
            {group.operations.map((operation) => (
              <li key={operation.id} className={classes.row}>
                <span className={classes.text}>
                  <span className={classes.title}>
                    <Name operation={operation} />
                  </span>
                  <span className={classes.time}>{formatTime(operation.createdAt)}</span>
                </span>
                <span className={amountClass(operation)}>{signedAmount(operation, currency)}</span>
              </li>
            ))}
          </ul>
        </section>
      ))}
    </div>
  );
}

/** Десктоп: таблица с остатком после каждой операции. */
export function OperationsTable({ operations, currency }: OperationsProps) {
  return (
    <div className={classes.tableCard}>
      <table className={classes.table}>
        <thead>
          <tr>
            <th scope="col">Операция</th>
            <th scope="col">Дата</th>
            <th scope="col" className={classes.right}>
              Остаток
            </th>
            <th scope="col" className={classes.right}>
              Сумма
            </th>
          </tr>
        </thead>
        <tbody>
          {operations.map((operation) => (
            <tr key={operation.id}>
              <td className={classes.title}>
                <Name operation={operation} />
              </td>
              <td className={classes.time}>
                {formatDay(operation.createdAt)}, {formatTime(operation.createdAt)}
              </td>
              <td className={classNames(classes.right, classes.time)}>
                {formatMoney(operation.balanceAfter, currency)}
              </td>
              <td className={classNames(classes.right, amountClass(operation))}>
                {signedAmount(operation, currency)}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
