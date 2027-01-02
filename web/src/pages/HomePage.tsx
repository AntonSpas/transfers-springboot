import { Button, Skeleton, Title, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { accountsQueryOptions } from '../api/accounts';
import { describeApiError } from '../api/errorMessages';
import { AccountCard } from '../accounts/AccountCard';
import { accountLabels, splitMainAccount } from '../accounts/accountLabels';
import { useProfile } from '../api/profile';
import { RecentTransfers } from '../history/RecentTransfers';
import { useIsDesktop } from '../layout/useIsDesktop';
import { paths } from '../routes/paths';
import { liveRefresh } from '../api/liveRefresh';
import classes from './HomePage.module.css';
import { TransferForm } from './TransferPage';
import { usePageTitle } from './usePageTitle';

function greeting(now: Date): string {
  const hour = now.getHours();
  if (hour >= 5 && hour < 12) {
    return 'Доброе утро';
  }
  if (hour >= 12 && hour < 18) {
    return 'Добрый день';
  }
  if (hour >= 18 && hour < 23) {
    return 'Добрый вечер';
  }
  return 'Доброй ночи';
}

function AccountsSkeleton() {
  return (
    <div className={classes.cards} role="status" aria-label="Загрузка счетов">
      <Skeleton height={150} radius={20} className={classes.mainCell} />
      <Skeleton height={76} radius={16} />
      <Skeleton height={76} radius={16} />
    </div>
  );
}

/** Главная: счета и последние переводы, на десктопе ещё и форма перевода справа. */
export function HomePage() {
  usePageTitle('Главная');
  const isDesktop = useIsDesktop();
  const { email, firstName } = useProfile();
  const accounts = useQuery({ ...accountsQueryOptions, ...liveRefresh });

  const list = accounts.data ?? [];
  const labels = accountLabels(list);
  const { main, others } = splitMainAccount(list);

  const header = isDesktop ? (
    <div className={classes.headerDesktop}>
      <Title order={1}>Главная</Title>
      <div className={classes.headerActions}>
        <Button component={Link} to={paths.newAccount} variant="default" size="md">
          Открыть счёт
        </Button>
        <Button component={Link} to={paths.transfer} size="md">
          Новый перевод
        </Button>
      </div>
    </div>
  ) : (
    <div className={classes.headerMobile}>
      <VisuallyHidden component="h1">Главная</VisuallyHidden>
      <div className={classes.greeting}>
        <span>
          {greeting(new Date())}
          {firstName === undefined ? null : `, ${firstName}`}
        </span>
        <span className={classes.sub}>Ваши счета</span>
      </div>
      <Link to={paths.profile} className={classes.avatar} aria-label="Профиль">
        {(firstName ?? email ?? 'Профиль').charAt(0).toUpperCase()}
      </Link>
    </div>
  );

  const showPanel = isDesktop && main !== undefined;

  let body;
  if (accounts.isPending) {
    body = <AccountsSkeleton />;
  } else if (accounts.isLoadingError) {
    body = (
      <div role="alert" className={classes.problem}>
        <p>{describeApiError(accounts.error)}</p>
        <Button
          variant="default"
          loading={accounts.isFetching}
          onClick={() => {
            void accounts.refetch();
          }}
        >
          Повторить
        </Button>
      </div>
    );
  } else if (main === undefined) {
    body = (
      <div className={classes.empty}>
        <p className={classes.emptyTitle}>У вас пока нет счетов</p>
        <p className={classes.emptyText}>
          Откройте первый счёт, чтобы пополнять его и переводить деньги.
        </p>
        <Button component={Link} to={paths.newAccount}>
          Открыть счёт
        </Button>
      </div>
    );
  } else {
    body = (
      <>
        <div className={classes.cards}>
          <div className={classes.mainCell}>
            <AccountCard
              main
              accountId={main.id}
              label={labels.get(main.id) ?? main.currency}
              balance={main.balance}
              currency={main.currency}
            />
          </div>
          {others.map((account) => (
            <AccountCard
              key={account.id}
              accountId={account.id}
              label={labels.get(account.id) ?? account.currency}
              balance={account.balance}
              currency={account.currency}
            />
          ))}
        </div>
        {isDesktop ? null : (
          <Link to={paths.newAccount} className={classes.addAccount}>
            + Открыть счёт
          </Link>
        )}
      </>
    );
  }

  return (
    <div className={classes.page}>
      {header}
      {body}
      {main !== undefined || accounts.isLoadingError ? (
        <div className={classes.columns} data-panel={showPanel || undefined}>
          <RecentTransfers ownIds={new Set(list.map((a) => a.id))} />
          {showPanel ? (
            <section className={classes.panel} aria-labelledby="home-transfer">
              <TransferForm
                embedded
                heading={
                  <Title order={2} size="h4" id="home-transfer">
                    Новый перевод
                  </Title>
                }
              />
            </section>
          ) : null}
        </div>
      ) : null}
    </div>
  );
}
