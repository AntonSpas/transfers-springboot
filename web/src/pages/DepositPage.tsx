import { Button, NativeSelect, Stack, Text, TextInput, Title } from '@mantine/core';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useRef, useState, type SubmitEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import { accountsQueryKey, accountsQueryOptions, requestDeposit } from '../api/accounts';
import { describeApiError } from '../api/errorMessages';
import { transactionsQueryKey } from '../api/transactions';
import { accountLabels } from '../accounts/accountLabels';
import { Chevron } from '../layout/Chevron';
import { MINOR_UNITS, currencyName } from '../lib/currencies';
import { newIdempotencyKey } from '../lib/idempotency';
import {
  addAmounts,
  currencySymbol,
  formatAmount,
  formatMoney,
  isPositiveAmount,
  parseAmountInput,
  significantDecimals,
} from '../lib/money';
import { paths } from '../routes/paths';
import classes from './DepositPage.module.css';
import { describeDepositFailure, type DepositFailure } from './depositErrors';
import { usePageTitle } from './usePageTitle';

const QUICK_AMOUNTS = ['1000', '5000', '10000'] as const;

/** Ключ привязан к счёту и сумме: те же данные это повтор попытки, другие это новое пополнение. */
interface Attempt {
  key: string;
  accountId: string;
  amount: string;
}

function validateAmount(text: string): { amount?: string; error?: string } {
  if (text.trim() === '') {
    return { error: 'Введите сумму' };
  }
  const amount = parseAmountInput(text);
  if (amount === undefined) {
    return { error: 'Введите сумму цифрами, например 1000 или 1000,50' };
  }
  if (!isPositiveAmount(amount)) {
    return { error: 'Сумма должна быть больше нуля' };
  }
  if (significantDecimals(amount) > MINOR_UNITS) {
    return { error: 'Не больше двух знаков после запятой' };
  }
  return { amount };
}

/** Пополнение счёта. В макете это нижняя панель; здесь отдельная страница с тем же содержимым. */
export function DepositPage() {
  usePageTitle('Пополнение счёта');
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [searchParams] = useSearchParams();
  const accounts = useQuery(accountsQueryOptions);

  const [chosenId, setChosenId] = useState<string | undefined>(undefined);
  const [text, setText] = useState('');
  const [failure, setFailure] = useState<DepositFailure>({});
  const attempt = useRef<Attempt | undefined>(undefined);

  const deposit = useMutation({
    mutationFn: requestDeposit,
    onSuccess: async (_operation, { accountId }) => {
      attempt.current = undefined;
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: accountsQueryKey }),
        queryClient.invalidateQueries({ queryKey: transactionsQueryKey(accountId) }),
      ]);
    },
    onError: (error) => {
      setFailure(describeDepositFailure(error));
    },
  });

  const list = accounts.data ?? [];
  const labels = accountLabels(list);
  const wanted = chosenId ?? searchParams.get('account');
  const account = list.find((a) => a.id === wanted) ?? list[0];
  const checked = validateAmount(text);

  function setAmountText(next: string) {
    setText(next);
    setFailure({});
  }

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (account === undefined || deposit.isPending) {
      return;
    }
    if (checked.amount === undefined) {
      setFailure({ amount: checked.error });
      return;
    }
    setFailure({});
    const same =
      attempt.current?.accountId === account.id && attempt.current.amount === checked.amount;
    attempt.current = same
      ? attempt.current
      : { key: newIdempotencyKey(), accountId: account.id, amount: checked.amount };
    deposit.mutate({
      accountId: account.id,
      amount: checked.amount,
      idempotencyKey: attempt.current?.key ?? '',
    });
  }

  function addQuick(step: string) {
    const current = text.trim() === '' ? '0' : parseAmountInput(text);
    const sum = current === undefined ? undefined : addAmounts(current, step);
    if (sum !== undefined) {
      setAmountText(formatAmount(sum));
    }
  }

  const heading = (
    <div className={classes.heading}>
      <Link to={paths.home} className={classes.back} aria-label="Назад">
        <Chevron direction="left" />
      </Link>
      <Title order={1}>Пополнение счёта</Title>
    </div>
  );

  if (accounts.isPending) {
    return (
      <Stack gap="lg" maw={480}>
        {heading}
        <div role="status" aria-label="Загрузка счетов" className={classes.skeleton} />
      </Stack>
    );
  }

  if (accounts.isError) {
    return (
      <Stack gap="lg" maw={480}>
        {heading}
        <div role="alert" className={classes.banner}>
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
      </Stack>
    );
  }

  if (account === undefined) {
    return (
      <Stack gap="lg" maw={480}>
        {heading}
        <Text c="dimmed">У вас пока нет счетов. Откройте счёт, чтобы его пополнить.</Text>
        <Button component={Link} to={paths.newAccount} size="lg">
          Открыть счёт
        </Button>
      </Stack>
    );
  }

  const label = labels.get(account.id) ?? account.currency;

  if (deposit.isSuccess) {
    return (
      <Stack gap="lg" maw={480}>
        {heading}
        <div className={classes.success} role="status">
          <span className={classes.successTitle}>
            Счёт пополнен на {formatMoney(deposit.data.amount, account.currency)}
          </span>
          <span className={classes.successText}>
            {label}: на счёте {formatMoney(deposit.data.balanceAfter, account.currency)}
          </span>
        </div>
        <Button
          size="lg"
          onClick={() => {
            void navigate(paths.home);
          }}
        >
          Готово
        </Button>
        <Button
          size="lg"
          variant="default"
          onClick={() => {
            deposit.reset();
            setText('');
          }}
        >
          Пополнить ещё
        </Button>
      </Stack>
    );
  }

  const buttonLabel =
    checked.amount !== undefined && isPositiveAmount(checked.amount)
      ? `Пополнить на ${formatMoney(checked.amount, account.currency)}`
      : 'Пополнить';

  return (
    <Stack gap="lg" maw={480}>
      {heading}
      <form className={classes.form} onSubmit={handleSubmit} noValidate>
        {failure.banner ? (
          <div role="alert" className={classes.banner}>
            {failure.banner}
          </div>
        ) : null}

        {list.length > 1 ? (
          <NativeSelect
            label="Счёт"
            value={account.id}
            data={list.map((a) => ({
              value: a.id,
              label: `${labels.get(a.id) ?? currencyName(a.currency)} · ${formatMoney(a.balance, a.currency)}`,
            }))}
            onChange={(event) => {
              setChosenId(event.currentTarget.value);
              setFailure({});
            }}
          />
        ) : (
          <div className={classes.single}>
            <span>{label}</span>
            <span className={classes.balance}>
              {formatMoney(account.balance, account.currency)}
            </span>
          </div>
        )}

        <TextInput
          label={`Сумма, ${currencySymbol(account.currency)}`}
          inputMode="decimal"
          autoComplete="off"
          placeholder="0,00"
          size="xl"
          classNames={{ input: classes.amountInput }}
          value={text}
          error={failure.amount}
          onChange={(event) => {
            setAmountText(event.currentTarget.value);
          }}
        />

        <div className={classes.quick}>
          {QUICK_AMOUNTS.map((step) => (
            <Button
              key={step}
              type="button"
              variant="default"
              classNames={{ root: classes.quickButton }}
              onClick={() => {
                addQuick(step);
              }}
            >
              +{formatAmount(step).replace(/[,.]00$/, '')}
            </Button>
          ))}
        </div>

        <Button type="submit" size="xl" loading={deposit.isPending}>
          {buttonLabel}
        </Button>
      </form>
    </Stack>
  );
}
