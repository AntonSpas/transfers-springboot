import { Paper, Stack, Text, Title } from '@mantine/core';
import { Link } from 'react-router';
import { Chevron } from '../layout/Chevron';
import { paths } from '../routes/paths';
import classes from './MorePage.module.css';
import { usePageTitle } from './usePageTitle';

interface MoreEntry {
  to: string;
  title: string;
  subtitle: string;
}

const accountEntries: readonly MoreEntry[] = [
  { to: paths.deposit, title: 'Пополнить счёт', subtitle: 'Выберите счёт и сумму' },
  { to: paths.newAccount, title: 'Открыть счёт', subtitle: 'Рубли, доллары или евро' },
];

const sectionEntries: readonly MoreEntry[] = [
  {
    to: paths.notifications,
    title: 'Уведомления',
    subtitle: 'Отправленные и полученные переводы',
  },
  { to: paths.profile, title: 'Профиль и тема', subtitle: 'Оформление и выход' },
];

function Section({ title, entries }: { title: string; entries: readonly MoreEntry[] }) {
  return (
    <Stack gap="xs">
      <Text c="dimmed" size="sm" component="h2" fw={400} m={0} pl="xs">
        {title}
      </Text>
      <Paper withBorder className={classes.group}>
        {entries.map((entry) => (
          <Link key={entry.to} to={entry.to} className={classes.row}>
            <span className={classes.text}>
              <span className={classes.title}>{entry.title}</span>
              <span className={classes.subtitle}>{entry.subtitle}</span>
            </span>
            <Chevron />
          </Link>
        ))}
      </Paper>
    </Stack>
  );
}

/** Экран «Ещё» (маршрут /more) для телефона и планшета: список вторичных действий и разделов. */
export function MorePage() {
  usePageTitle('Ещё');
  return (
    <Stack gap="lg" maw={640}>
      <Title order={1}>Ещё</Title>
      <Section title="Счета" entries={accountEntries} />
      <Section title="Разделы" entries={sectionEntries} />
    </Stack>
  );
}
