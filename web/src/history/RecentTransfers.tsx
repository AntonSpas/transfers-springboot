import { Button, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { describeApiError } from '../api/errorMessages';
import { liveRefresh } from '../api/liveRefresh';
import { transfersQueryOptions } from '../api/transfers';
import { useIsDesktop } from '../layout/useIsDesktop';
import { paths } from '../routes/paths';
import classes from './TransferHistory.module.css';
import { TransferCards, TransferTable } from './TransferList';

export const RECENT_TRANSFERS = 5;

/** Блок на главной: последние переводы и ссылка на весь список. */
export function RecentTransfers({ ownIds }: { ownIds: ReadonlySet<string> }) {
  const isDesktop = useIsDesktop();
  const recent = useQuery({
    ...transfersQueryOptions({
      direction: 'all',
      status: undefined,
      days: undefined,
      page: 0,
      size: RECENT_TRANSFERS,
    }),
    ...liveRefresh,
  });

  let body;
  if (recent.isPending) {
    body = <div role="status" aria-label="Загрузка переводов" className={classes.skeleton} />;
  } else if (recent.data === undefined) {
    body = (
      <div role="alert" className={classes.problem}>
        <p>{describeApiError(recent.error)}</p>
        <Button
          variant="default"
          loading={recent.isFetching}
          onClick={() => {
            void recent.refetch();
          }}
        >
          Повторить
        </Button>
      </div>
    );
  } else if (recent.data.content.length === 0) {
    body = (
      <div className={classes.empty}>
        <p>Переводов пока нет.</p>
      </div>
    );
  } else {
    const View = isDesktop ? TransferTable : TransferCards;
    body = <View items={recent.data.content} ownIds={ownIds} />;
  }

  return (
    <section className={classes.stack} aria-labelledby="recent-transfers">
      <div className={classes.recentHeader}>
        <Title order={2} size="h4" id="recent-transfers">
          Последние переводы
        </Title>
        <Button component={Link} to={`${paths.history}?tab=transfers`} variant="subtle" size="sm">
          Все переводы
        </Button>
      </div>
      {body}
    </section>
  );
}
