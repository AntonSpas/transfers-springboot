import { Button } from '@mantine/core';
import { useInfiniteQuery } from '@tanstack/react-query';
import { describeApiError } from '../api/errorMessages';
import { ApiError } from '../api/errors';
import { liveRefresh } from '../api/liveRefresh';
import { transactionsQueryOptions } from '../api/transactions';
import { useIsDesktop } from '../layout/useIsDesktop';
import classes from './AccountOperations.module.css';
import { OperationsList, OperationsTable } from './OperationsList';
import { mergePages } from './operations';

function describeHistoryFailure(error: unknown): string {
  if (
    error instanceof ApiError &&
    (error.code === 'FORBIDDEN' || error.code === 'ACCOUNT_NOT_FOUND')
  ) {
    return 'Этот счёт недоступен. Выберите другой.';
  }
  return describeApiError(error);
}

interface AccountOperationsProps {
  accountId: string;
  currency: string;
}

/** Операции одного счёта: загрузка, пусто, ошибка с повтором и подгрузка следующих страниц. */
export function AccountOperations({ accountId, currency }: AccountOperationsProps) {
  const isDesktop = useIsDesktop();
  const history = useInfiniteQuery({
    ...transactionsQueryOptions(accountId),
    ...liveRefresh,
  });

  if (history.isPending) {
    return <div role="status" aria-label="Загрузка операций" className={classes.skeleton} />;
  }

  // Ошибка без единой загруженной страницы: показать нечего.
  if (history.data === undefined) {
    return (
      <div role="alert" className={classes.problem}>
        <p>{describeHistoryFailure(history.error)}</p>
        <Button
          variant="default"
          loading={history.isFetching}
          onClick={() => {
            void history.refetch();
          }}
        >
          Повторить
        </Button>
      </div>
    );
  }

  const operations = mergePages(history.data.pages);
  if (operations.length === 0) {
    return <p className={classes.empty}>По этому счёту операций пока нет.</p>;
  }

  const View = isDesktop ? OperationsTable : OperationsList;
  return (
    <div className={classes.stack}>
      <View operations={operations} currency={currency} />
      {history.isFetchNextPageError ? (
        <div role="alert" className={classes.problem}>
          <p>{describeHistoryFailure(history.error)}</p>
        </div>
      ) : null}
      {history.hasNextPage ? (
        <Button
          variant="default"
          size="md"
          loading={history.isFetchingNextPage}
          onClick={() => {
            void history.fetchNextPage();
          }}
        >
          Показать ещё
        </Button>
      ) : null}
    </div>
  );
}
