import { Button, NativeSelect, SegmentedControl } from '@mantine/core';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router';
import { describeApiError } from '../api/errorMessages';
import { ApiError } from '../api/errors';
import { liveRefresh } from '../api/liveRefresh';
import { transfersQueryOptions } from '../api/transfers';
import { useIsDesktop } from '../layout/useIsDesktop';
import classes from './TransferHistory.module.css';
import { TransferCards, TransferTable } from './TransferList';
import {
  DIRECTIONS,
  PERIODS,
  readFilters,
  statusesFor,
  statusOptions,
  writeFilters,
  type TransferFilters,
} from './transferFilters';

export const TRANSFERS_PAGE_SIZE = 20;

/** Вкладка «Переводы»: фильтры (хранятся в адресе), список и страницы. */
export function TransferHistory({ ownIds }: { ownIds: ReadonlySet<string> }) {
  const isDesktop = useIsDesktop();
  const [searchParams, setSearchParams] = useSearchParams();
  const filters = readFilters(searchParams);
  const transfers = useQuery({
    ...transfersQueryOptions({ ...filters, size: TRANSFERS_PAGE_SIZE }),
    ...liveRefresh,
    // Пока грузится другая страница или фильтр, прежний список остаётся на экране.
    placeholderData: keepPreviousData,
  });

  function apply(next: Partial<TransferFilters>) {
    // Смена фильтра возвращает на первую страницу.
    setSearchParams(writeFilters({ ...filters, page: 0, ...next }), { replace: true });
  }

  const filtered =
    filters.direction !== 'all' || filters.status !== undefined || filters.days !== undefined;
  const reset = (
    <Button
      variant="default"
      size="md"
      onClick={() => {
        apply({ direction: 'all', status: undefined, days: undefined });
      }}
    >
      Сбросить фильтры
    </Button>
  );

  let body;
  if (transfers.isPending) {
    body = <div role="status" aria-label="Загрузка переводов" className={classes.skeleton} />;
  } else if (transfers.data === undefined) {
    const badFilter =
      transfers.error instanceof ApiError && transfers.error.code === 'INVALID_LIST_PARAMETER';
    body = (
      <div role="alert" className={classes.problem}>
        <p>
          {badFilter
            ? 'Сервер не принял фильтры списка. Сбросьте их и попробуйте ещё раз.'
            : describeApiError(transfers.error)}
        </p>
        {badFilter ? (
          reset
        ) : (
          <Button
            variant="default"
            loading={transfers.isFetching}
            onClick={() => {
              void transfers.refetch();
            }}
          >
            Повторить
          </Button>
        )}
      </div>
    );
  } else {
    const { content, page, size, totalElements, totalPages } = transfers.data;
    const View = isDesktop ? TransferTable : TransferCards;
    body = (
      <div className={classes.stack} aria-busy={transfers.isPlaceholderData}>
        {content.length === 0 ? (
          <div className={classes.empty}>
            <p>{filtered ? 'По этим фильтрам переводов нет.' : 'Переводов пока нет.'}</p>
            {filters.direction === 'incoming' ? (
              <p>Старые входящие переводы видны только в «Операциях счёта».</p>
            ) : null}
            {filtered ? reset : null}
          </div>
        ) : (
          <View items={content} ownIds={ownIds} />
        )}
        {totalPages > 1 || filters.page > 0 ? (
          <nav className={classes.pages} aria-label="Страницы списка">
            <span className={classes.count}>
              {content.length === 0
                ? ''
                : `Показано ${String(page * size + 1)}–${String(page * size + content.length)} из ${String(totalElements)}`}
            </span>
            <Button
              variant="default"
              size="md"
              disabled={filters.page === 0}
              onClick={() => {
                apply({ page: filters.page - 1 });
              }}
            >
              Назад
            </Button>
            <Button
              variant="default"
              size="md"
              disabled={filters.page + 1 >= totalPages}
              onClick={() => {
                apply({ page: filters.page + 1 });
              }}
            >
              Дальше
            </Button>
          </nav>
        ) : null}
      </div>
    );
  }

  return (
    <div className={classes.stack}>
      <div className={classes.filters}>
        <SegmentedControl
          aria-label="Направление"
          value={filters.direction}
          data={[...DIRECTIONS]}
          onChange={(value) => {
            const direction = DIRECTIONS.find((d) => d.value === value)?.value ?? 'all';
            // У входящих нет «в обработке» и «отклонён»: такой статус сбрасывается.
            apply({ direction, status: statusesFor(direction).find((s) => s === filters.status) });
          }}
        />
        <div className={classes.selects}>
          <NativeSelect
            aria-label="Статус"
            value={filters.status ?? ''}
            data={statusOptions(filters.direction)}
            onChange={(event) => {
              const value = event.currentTarget.value;
              apply({ status: statusesFor(filters.direction).find((s) => s === value) });
            }}
          />
          <NativeSelect
            aria-label="Период"
            value={filters.days === undefined ? '' : String(filters.days)}
            data={[...PERIODS]}
            onChange={(event) => {
              const value = event.currentTarget.value;
              apply({ days: value ? Number(value) : undefined });
            }}
          />
        </div>
      </div>
      {body}
    </div>
  );
}
