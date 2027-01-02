import { Button, Stack, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { Link, Navigate } from 'react-router';
import { accountsQueryOptions } from '../api/accounts';
import { useProfile } from '../api/profile';
import { useSession } from '../auth/useSession';
import { Chevron } from '../layout/Chevron';
import { useIsDesktop } from '../layout/useIsDesktop';
import { plural } from '../lib/plural';
import { paths } from '../routes/paths';
import { ThemeSwitcher } from '../theme/ThemeSwitcher';
import classes from './ProfilePage.module.css';
import { usePageTitle } from './usePageTitle';

const ACCOUNT_FORMS = ['счёт', 'счёта', 'счетов'] as const;

/** Профиль (телефон и планшет): имя, почта и число счетов, тема, выход. На десктопе страницы нет. */
export function ProfilePage() {
  usePageTitle('Профиль');
  const isDesktop = useIsDesktop();
  const { signOut } = useSession();
  const { email, fullName } = useProfile();
  const accounts = useQuery(accountsQueryOptions);

  // На десктопе отдельной страницы профиля нет: тема и пользователь уже в боковом меню.
  if (isDesktop) {
    return <Navigate to={paths.home} replace />;
  }

  const title = fullName ?? email ?? 'Пользователь';
  const count = accounts.data?.length;

  return (
    <Stack gap="lg" maw={480}>
      <div className={classes.heading}>
        <Link to={paths.more} className={classes.back} aria-label="Назад">
          <Chevron direction="left" />
        </Link>
        <Title order={1}>Профиль</Title>
      </div>

      <div className={classes.card}>
        <span className={classes.avatar} aria-hidden="true">
          {title.charAt(0).toUpperCase()}
        </span>
        <span className={classes.who}>
          <span className={classes.name}>{title}</span>
          {fullName === undefined || email === undefined ? null : (
            <span className={classes.email}>{email}</span>
          )}
          {count === undefined ? null : (
            <span className={classes.count}>
              {String(count)} {plural(count, ACCOUNT_FORMS)}
            </span>
          )}
        </span>
      </div>

      <Stack gap="xs">
        <Text fw={500}>Тема оформления</Text>
        <ThemeSwitcher />
      </Stack>

      <Stack gap="xs">
        <Text fw={500}>Сессия</Text>
        <Button
          variant="default"
          // Красная кнопка по макету: цвета из токенов ошибки, фон прозрачный.
          vars={() => ({
            root: {
              '--button-bg': 'transparent',
              '--button-hover': 'var(--app-error-bg)',
              '--button-color': 'var(--app-error-text)',
              '--button-bd': '1px solid var(--app-error-border)',
            },
          })}
          onClick={() => {
            void signOut();
          }}
        >
          Выйти
        </Button>
        <Text c="dimmed" size="sm">
          После выхода продолжить сессию на этом устройстве нельзя, потребуется войти снова.
        </Text>
      </Stack>
    </Stack>
  );
}
