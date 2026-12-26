import { Button, NativeSelect, Stack, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { Link, useSearchParams } from 'react-router';
import { accountLabels, splitMainAccount } from '../accounts/accountLabels';
import { accountsQueryOptions } from '../api/accounts';
import { describeApiError } from '../api/errorMessages';
import { AccountOperations } from '../history/AccountOperations';
import { formatMoney } from '../lib/money';
import { paths } from '../routes/paths';
import classes from './HistoryPage.module.css';
import { usePageTitle } from './usePageTitle';

/**
 * История: операции выбранного счёта. Выбор хранится в адресе (`?account=`), поэтому переживает перезагрузку
 * и кнопку «Назад». Вкладка «Переводы» добавляется в задаче 2.14.
 */
export function HistoryPage() {
  usePageTitle('История');
  const [searchParams, setSearchParams] = useSearchParams();
  const accounts = useQuery(accountsQueryOptions);

  const list = accounts.data ?? [];
  const labels = accountLabels(list);
  const account =
    list.find((a) => a.id === searchParams.get('account')) ?? splitMainAccount(list).main;

  let body;
  if (accounts.isPending) {
    body = <div role="status" aria-label="Загрузка счетов" className={classes.skeleton} />;
  } else if (accounts.isLoadingError) {
    body = (
      <div role="alert" className={classes.problem}>
        <p>{describeApiError(accounts.error)}</p>
        <Button
          variant="default"
          onClick={() => {
            void accounts.refetch();
          }}
        >
          Повторить
        </Button>
      </div>
    );
  } else if (account === undefined) {
    body = (
      <>
        <Text c="dimmed">У вас пока нет счетов, поэтому и операций нет.</Text>
        <Button component={Link} to={paths.newAccount} size="lg">
          Открыть счёт
        </Button>
      </>
    );
  } else {
    body = (
      <>
        <NativeSelect
          label="Счёт"
          className={classes.select}
          value={account.id}
          data={list.map((a) => ({
            value: a.id,
            label: `${labels.get(a.id) ?? a.currency} · ${formatMoney(a.balance, a.currency)}`,
          }))}
          onChange={(event) => {
            setSearchParams({ account: event.currentTarget.value }, { replace: true });
          }}
        />
        {/* key: при смене счёта состояние подгрузки начинается заново. */}
        <AccountOperations key={account.id} accountId={account.id} currency={account.currency} />
      </>
    );
  }

  return (
    <Stack gap="md">
      <Title order={1}>История</Title>
      <Title order={2} className={classes.section}>
        Операции счёта
      </Title>
      {body}
    </Stack>
  );
}
