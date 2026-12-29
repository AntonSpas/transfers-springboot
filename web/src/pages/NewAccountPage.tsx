import { Button, SegmentedControl, Stack, Text, Title } from '@mantine/core';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { accountsQueryKey, requestCreateAccount } from '../api/accounts';
import { describeApiError } from '../api/errorMessages';
import { ApiError } from '../api/errors';
import { Chevron } from '../layout/Chevron';
import { SUPPORTED_CURRENCIES, currencyName } from '../lib/currencies';
import { paths } from '../routes/paths';
import classes from './NewAccountPage.module.css';
import { usePageTitle } from './usePageTitle';

function describeCreateFailure(error: unknown): string {
  if (error instanceof ApiError && error.code === 'CURRENCY_NOT_SUPPORTED') {
    return 'Эта валюта пока не поддерживается. Выберите другую.';
  }
  return describeApiError(error);
}

/** Открытие счёта: выбор валюты и `POST /accounts`. Экрана нет в макетах: делается по правилам дизайна. */
export function NewAccountPage() {
  usePageTitle('Открыть счёт');
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [currency, setCurrency] = useState<string>(SUPPORTED_CURRENCIES[0]);

  const create = useMutation({
    mutationFn: requestCreateAccount,
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: accountsQueryKey });
      await navigate(paths.home);
    },
  });

  return (
    <Stack gap="lg" maw={480}>
      <div className={classes.heading}>
        <Link to={paths.more} className={classes.back} aria-label="Назад">
          <Chevron direction="left" />
        </Link>
        <Title order={1}>Открыть счёт</Title>
      </div>
      <Text c="dimmed">
        Выберите валюту нового счёта. Баланс будет нулевым, пополнить его можно сразу.
      </Text>

      <Stack gap="xs">
        <Text fw={500} id="currency-label">
          Валюта
        </Text>
        <SegmentedControl
          fullWidth
          size="md"
          aria-labelledby="currency-label"
          value={currency}
          onChange={setCurrency}
          data={SUPPORTED_CURRENCIES.map((code) => ({ value: code, label: currencyName(code) }))}
        />
      </Stack>

      {create.isError ? (
        <div role="alert" className={classes.banner}>
          {describeCreateFailure(create.error)}
        </div>
      ) : null}

      <Button
        size="lg"
        loading={create.isPending}
        onClick={() => {
          create.mutate(currency);
        }}
      >
        Открыть счёт
      </Button>
    </Stack>
  );
}
