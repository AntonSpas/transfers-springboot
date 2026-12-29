import { Button, Stack, Title } from '@mantine/core';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router';
import { describeApiError } from '../api/errorMessages';
import { notificationsQueryOptions } from '../api/notificationsQuery';
import { formatDay, formatTime } from '../lib/dates';
import classes from './NotificationsPage.module.css';
import { usePageTitle } from './usePageTitle';

/**
 * Уведомления. Текст берётся из `message` как есть: клиент его не пересобирает. Отметки «прочитано» в API нет,
 * поэтому значка «новое» нет.
 */
export function NotificationsPage() {
  usePageTitle('Уведомления');
  const [searchParams, setSearchParams] = useSearchParams();
  // В адресе страницы считаются с единицы, в API с нуля.
  const fromUrl = Number(searchParams.get('page') ?? '1');
  const page = Number.isInteger(fromUrl) && fromUrl > 1 ? fromUrl - 1 : 0;
  const notifications = useQuery({
    ...notificationsQueryOptions(page),
    placeholderData: keepPreviousData,
  });

  function goTo(next: number) {
    setSearchParams(next > 0 ? { page: String(next + 1) } : {}, { replace: true });
  }

  let body;
  if (notifications.isPending) {
    body = <div role="status" aria-label="Загрузка уведомлений" className={classes.skeleton} />;
  } else if (notifications.data === undefined) {
    body = (
      <div role="alert" className={classes.problem}>
        <p>{describeApiError(notifications.error)}</p>
        <Button
          variant="default"
          loading={notifications.isFetching}
          onClick={() => {
            void notifications.refetch();
          }}
        >
          Повторить
        </Button>
      </div>
    );
  } else {
    const { content, totalPages } = notifications.data;
    body = (
      <>
        {notifications.isError ? (
          <p role="status" className={classes.hint}>
            Не получается обновить список. Показано то, что загрузилось раньше.
          </p>
        ) : null}
        {content.length === 0 ? (
          <p className={classes.empty}>
            {page === 0 ? 'Уведомлений пока нет.' : 'На этой странице уведомлений нет.'}
          </p>
        ) : (
          <ul className={classes.list} aria-busy={notifications.isPlaceholderData}>
            {content.map((item) => (
              <li key={item.id} className={classes.card}>
                <span className={classes.message}>{item.message}</span>
                <span className={classes.date}>
                  {formatDay(item.createdAt)}, {formatTime(item.createdAt)}
                </span>
              </li>
            ))}
          </ul>
        )}
        {totalPages > 1 || page > 0 ? (
          <nav className={classes.pages} aria-label="Страницы списка">
            <Button
              variant="default"
              size="md"
              disabled={page === 0}
              onClick={() => {
                goTo(page - 1);
              }}
            >
              Новее
            </Button>
            <Button
              variant="default"
              size="md"
              disabled={page + 1 >= totalPages}
              onClick={() => {
                goTo(page + 1);
              }}
            >
              Старее
            </Button>
          </nav>
        ) : null}
        <p className={classes.hint}>Список обновляется сам, пока открыта эта страница.</p>
      </>
    );
  }

  return (
    <Stack gap="md" maw={640}>
      <Title order={1}>Уведомления</Title>
      {body}
    </Stack>
  );
}
