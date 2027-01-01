import { Button, NativeSelect, Stack, Text, TextInput, Title } from '@mantine/core';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useRef, useState, type ReactNode, type SubmitEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { accountLabels, splitMainAccount } from '../accounts/accountLabels';
import { accountsQueryKey, accountsQueryOptions } from '../api/accounts';
import { describeApiError } from '../api/errorMessages';
import { transactionsQueryKey } from '../api/transactions';
import { requestTransfer, transfersQueryKey } from '../api/transfers';
import { validateEmail } from '../auth/validation';
import { checkAmountField } from '../lib/amountField';
import { newIdempotencyKey } from '../lib/idempotency';
import { currencySymbol, formatMoney, isGreaterAmount } from '../lib/money';
import { paths } from '../routes/paths';
import { FeeSummary } from '../transfer/FeeSummary';
import { RecipientStatus } from '../transfer/RecipientStatus';
import { describeTransferFailure } from '../transfer/transferErrors';
import { TransferResult } from '../transfer/TransferResult';
import { useRecipientLookup } from '../transfer/useRecipientLookup';
import { useTransferFee } from '../transfer/useTransferFee';
import classes from './TransferPage.module.css';
import { usePageTitle } from './usePageTitle';

interface Errors {
  email?: string;
  amount?: string;
  /** Нажали «Отправить», пока получатель ещё не найден. */
  waiting?: boolean;
}

/** Ключ привязан к данным перевода: те же данные это повтор попытки, другие это новый перевод. */
interface Attempt {
  key: string;
  fromAccountId: string;
  toAccountId: string;
  amount: string;
  currency: string;
}

/** Страница «Новый перевод» (на десктопе та же форма есть и на главной). */
export function TransferPage() {
  usePageTitle('Новый перевод');
  return <TransferForm heading={<Title order={1}>Новый перевод</Title>} />;
}

interface TransferFormProps {
  heading: ReactNode;
  /** Форма в колонке на главной: занимает её ширину, поля меньше, без кнопки «Готово». */
  embedded?: boolean;
}

/**
 * Форма перевода: счёт списания, почта получателя и сумма. Валюта перевода всегда равна валюте счёта списания:
 * получатель ищется по ней. Комиссию считает только бэкенд: по введённой сумме форма спрашивает у него расчёт.
 * Ключ идемпотентности живёт, пока открыта страница: повтор после сбоя идёт с тем же ключом.
 */
export function TransferForm({ heading, embedded = false }: TransferFormProps) {
  const width = embedded ? undefined : 480;
  const gap = embedded ? 'md' : 'lg';
  const [searchParams] = useSearchParams();
  const accounts = useQuery(accountsQueryOptions);

  const [chosenId, setChosenId] = useState<string | undefined>(undefined);
  const [email, setEmail] = useState('');
  const [text, setText] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [failure, setFailure] = useState<string | undefined>(undefined);
  const attempt = useRef<Attempt | undefined>(undefined);
  // Не `isPending`: два нажатия подряд успевают пройти раньше, чем React перерисует экран.
  const inFlight = useRef(false);
  const queryClient = useQueryClient();

  const send = useMutation({
    mutationFn: (variables: Attempt & { email: string; name: string | undefined }) =>
      requestTransfer({
        fromAccountId: variables.fromAccountId,
        toAccountId: variables.toAccountId,
        amount: variables.amount,
        currency: variables.currency,
        idempotencyKey: variables.key,
      }),
    onSuccess: () => {
      attempt.current = undefined;
    },
    onError: (error) => {
      setFailure(describeTransferFailure(error));
    },
    // Балансы обновляются и после ошибки: при обрыве связи перевод мог пройти.
    onSettled: (_transfer, _error, { fromAccountId, toAccountId }) => {
      inFlight.current = false;
      void queryClient.invalidateQueries({ queryKey: accountsQueryKey });
      void queryClient.invalidateQueries({ queryKey: transfersQueryKey });
      void queryClient.invalidateQueries({ queryKey: transactionsQueryKey(fromAccountId) });
      void queryClient.invalidateQueries({ queryKey: transactionsQueryKey(toAccountId) });
    },
  });

  const list = accounts.data ?? [];
  const labels = accountLabels(list);
  const wanted = chosenId ?? searchParams.get('from');
  const account = list.find((a) => a.id === wanted) ?? splitMainAccount(list).main;
  const recipient = useRecipientLookup(email, account?.currency);
  const checked = checkAmountField(text);
  const fee = useTransferFee(account?.id, checked.amount);

  function changed() {
    setErrors({});
    setFailure(undefined);
  }

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (account === undefined || inFlight.current) {
      return;
    }
    const next: Errors = {};
    const emailError = validateEmail(email.trim());
    if (emailError !== undefined) {
      next.email = emailError;
    } else if (recipient.kind === 'idle' || recipient.kind === 'searching') {
      next.waiting = true;
    }
    const toAccountId =
      recipient.kind === 'found' && recipient.accountId !== account.id
        ? recipient.accountId
        : undefined;
    const previous = attempt.current;
    const isRetry =
      previous !== undefined &&
      previous.fromAccountId === account.id &&
      previous.toAccountId === toAccountId &&
      previous.amount === checked.amount;
    if (checked.amount === undefined) {
      next.amount = checked.error ?? 'Введите сумму';
    } else if (!isRetry && isGreaterAmount(checked.amount, account.balance)) {
      // При повторе не проверяем: если первый запрос всё же прошёл, баланс уже уменьшен.
      next.amount = 'На счёте недостаточно денег';
    } else if (!isRetry && fee.kind === 'ready' && isGreaterAmount(fee.total, account.balance)) {
      // Расчёт ещё не пришёл или не удался: не задерживаем, баланс всё равно проверит сервер.
      next.amount = 'На счёте не хватает денег на сумму и комиссию';
    }
    setErrors(next);
    setFailure(undefined);
    if (Object.keys(next).length > 0 || toAccountId === undefined || checked.amount === undefined) {
      return;
    }
    const current: Attempt = isRetry
      ? previous
      : {
          key: newIdempotencyKey(),
          fromAccountId: account.id,
          toAccountId,
          amount: checked.amount,
          currency: account.currency,
        };
    attempt.current = current;
    inFlight.current = true;
    send.mutate({
      ...current,
      email: email.trim().toLowerCase(),
      name: recipient.kind === 'found' ? recipient.name : undefined,
    });
  }

  if (accounts.isPending) {
    return (
      <Stack gap={gap} maw={width}>
        {heading}
        <div role="status" aria-label="Загрузка счетов" className={classes.skeleton} />
      </Stack>
    );
  }

  // Только если счета не прочитались ни разу. Сбой повторного чтения (например, после отправки, пока
  // account-service лежит) не должен убирать экран результата и останавливать опрос статуса.
  if (accounts.isLoadingError) {
    return (
      <Stack gap={gap} maw={width}>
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

  if (send.isSuccess) {
    return (
      <Stack gap={gap} maw={width}>
        {heading}
        <TransferResult
          transfer={send.data}
          email={send.variables.email}
          name={send.variables.name}
          showDone={!embedded}
          onAgain={(status) => {
            // После отказа форма остаётся заполненной: исправить сумму и отправить заново.
            if (status !== 'FAILED') {
              setEmail('');
              setText('');
            }
            setErrors({});
            send.reset();
          }}
        />
      </Stack>
    );
  }

  if (account === undefined) {
    return (
      <Stack gap={gap} maw={width}>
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
    <Stack gap={gap} maw={width}>
      {heading}
      <form className={classes.form} onSubmit={handleSubmit} noValidate>
        {failure !== undefined ? (
          <div role="alert" className={classes.banner}>
            {failure}
          </div>
        ) : null}
        <fieldset className={classes.fields} disabled={send.isPending}>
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
            error={
              errors.waiting && (recipient.kind === 'idle' || recipient.kind === 'searching')
                ? 'Дождитесь, пока найдётся получатель'
                : errors.email
            }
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
            size={embedded ? 'md' : 'xl'}
            classNames={embedded ? undefined : { input: classes.amountInput }}
            value={text}
            error={errors.amount}
            onChange={(event) => {
              setText(event.currentTarget.value);
              changed();
            }}
          />
        </fieldset>

        <FeeSummary state={fee} currency={account.currency} />

        <Button
          type="submit"
          size={embedded ? 'md' : 'xl'}
          loading={send.isPending}
          disabled={recipient.kind === 'rate-limited'}
        >
          {buttonLabel}
        </Button>
        <p className={classes.note}>
          Если ответ задержится, перевод получит статус «В обработке», результат придёт
          уведомлением.
        </p>
      </form>
    </Stack>
  );
}
