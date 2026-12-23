import { Button } from '@mantine/core';
import { Link } from 'react-router';
import { formatMoney } from '../lib/money';
import { paths } from '../routes/paths';
import classes from './AccountCard.module.css';

interface AccountCardProps {
  label: string;
  balance: string;
  currency: string;
  accountId: string;
  /** Главная карточка: крупная, с кнопками «Перевести» и «Пополнить». */
  main?: boolean;
}

/** Карточка счёта главной: подпись, баланс, у главной ещё действия. Баланс форматируется из строки. */
export function AccountCard({
  label,
  balance,
  currency,
  accountId,
  main = false,
}: AccountCardProps) {
  const depositTo = `${paths.deposit}?account=${encodeURIComponent(accountId)}`;
  return (
    <section className={main ? classes.main : classes.small} aria-label={`Счёт: ${label}`}>
      <span className={classes.label}>{label}</span>
      <span className={classes.balance}>{formatMoney(balance, currency)}</span>
      {main ? (
        <div className={classes.actions}>
          <Button component={Link} to={paths.transfer} size="md">
            Перевести
          </Button>
          <Button component={Link} to={depositTo} size="md" variant="default">
            Пополнить
          </Button>
        </div>
      ) : (
        <Link to={depositTo} className={classes.deposit}>
          Пополнить
        </Link>
      )}
    </section>
  );
}
