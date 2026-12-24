import { Button, NativeSelect, Stack, Text, TextInput, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useState, type SubmitEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { accountLabels, splitMainAccount } from '../accounts/accountLabels';
import { accountsQueryOptions } from '../api/accounts';
import { describeApiError } from '../api/errorMessages';
import { validateEmail } from '../auth/validation';
import { checkAmountField } from '../lib/amountField';
import { currencySymbol, formatMoney, isGreaterAmount } from '../lib/money';
import { paths } from '../routes/paths';
import { RecipientStatus } from '../transfer/RecipientStatus';
import { useRecipientLookup } from '../transfer/useRecipientLookup';
import classes from './TransferPage.module.css';
import { usePageTitle } from './usePageTitle';

interface Errors {
  email?: string;
  amount?: string;
}

/**
 * Новый перевод: счёт списания, почта получателя и сумма. Валюта перевода всегда равна валюте счёта списания:
 * получатель ищется по ней. Комиссию бэкенд считает при отправке, заранее она не показывается.
 * Сама отправка добавляется в задаче 2.12.
 */
export function TransferPage() {
  usePageTitle('Новый перевод');
  const [searchParams] = useSearchParams();
  const accounts = useQuery(accountsQueryOptions);

  const [chosenId, setChosenId] = useState<string | undefined>(undefined);
  const [email, setEmail] = useState('');
  const [text, setText] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [ready, setReady] = useState(false);

  const list = accounts.data ?? [];
  const labels = accountLabels(list);
  const wanted = chosenId ?? searchParams.get('from');
  const account = list.find((a) => a.id === wanted) ?? splitMainAccount(list).main;
  const recipient = useRecipientLookup(email, account?.currency);
  const checked = checkAmountField(text);

  function changed() {
    setErrors({});
    setReady(false);
  }

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (account === undefined) {
      return;
    }
    const next: Errors = {};
    const emailError = validateEmail(email.trim());
    if (emailError !== undefined) {
      next.email = emailError;
    }
    if (checked.amount === undefined) {
      next.amount = checked.error ?? 'Введите сумму';
    } else if (isGreaterAmount(checked.amount, account.balance)) {
      next.amount = 'На счёте недостаточно денег';
    }
    setErrors(next);
    setReady(
      next.email === undefined &&
        next.amount === undefined &&
        recipient.kind === 'found' &&
        recipient.accountId !== account.id,
    );
  }

  const heading = <Title order={1}>Новый перевод</Title>;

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
        <Text c="dimmed">У вас пока нет счетов. Откройте счёт и пополните его.</Text>
        <Button component={Link} to={paths.newAccount} size="lg">
          Открыть счёт
        </Button>
      </Stack>
    );
  }

  const buttonLabel =
    checked.amount === undefined
      ? 'Отправить'
      : `Отправить ${formatMoney(checked.amount, account.currency)}`;

  return (
    <Stack gap="lg" maw={480}>
      {heading}
      <form className={classes.form} onSubmit={handleSubmit} noValidate>
        <NativeSelect
          label="Со счёта"
          value={account.id}
          data={list.map((a) => ({
            value: a.id,
            label: `${labels.get(a.id) ?? a.currency} · ${formatMoney(a.balance, a.currency)}`,
          }))}
          onChange={(event) => {
            setChosenId(event.currentTarget.value);
            changed();
          }}
        />

        <TextInput
          label="Почта получателя"
          type="email"
          inputMode="email"
          autoComplete="off"
          value={email}
          error={errors.email}
          onChange={(event) => {
            setEmail(event.currentTarget.value);
            changed();
          }}
        />
        <RecipientStatus
          state={recipient}
          currency={account.currency}
          isSourceAccount={recipient.kind === 'found' && recipient.accountId === account.id}
        />

        <TextInput
          label={`Сумма, ${currencySymbol(account.currency)}`}
          inputMode="decimal"
          autoComplete="off"
          placeholder="0,00"
          size="xl"
          classNames={{ input: classes.amountInput }}
          value={text}
          error={errors.amount}
          onChange={(event) => {
            setText(event.currentTarget.value);
            changed();
          }}
        />

        <p className={classes.fee}>Комиссия рассчитывается при отправке.</p>

        <Button type="submit" size="xl" disabled={recipient.kind === 'rate-limited'}>
          {buttonLabel}
        </Button>
        {ready ? (
          <p role="status" className={classes.note}>
            Данные проверены. Отправка перевода появится в задаче 2.12.
          </p>
        ) : null}
        <p className={classes.note}>
          Если ответ задержится, перевод получит статус «В обработке», результат придёт
          уведомлением.
        </p>
      </form>
    </Stack>
  );
}
