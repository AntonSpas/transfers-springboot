import { Paper, Stack, Text, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link } from 'react-router';
import { Brand } from '../layout/Brand';
import classes from './AuthPage.module.css';
import { usePageTitle } from './usePageTitle';

interface AuthPageProps {
  title: string;
  task: string;
  switchText: string;
  switchLabel: string;
  switchTo: string;
  children?: ReactNode;
}

/** Общая оболочка входа и регистрации (без меню): по центру, карточка не шире 440 px. */
export function AuthPage({
  title,
  task,
  switchText,
  switchLabel,
  switchTo,
  children,
}: AuthPageProps) {
  usePageTitle(title);
  return (
    <main className={classes.page}>
      <div className={classes.column}>
        <Brand />
        <Paper withBorder p="xl">
          <Stack gap="md">
            <Title order={1}>{title}</Title>
            <Text c="dimmed">Форма появится в задаче {task}.</Text>
            {children}
            <Text c="dimmed" size="sm">
              {switchText} <Link to={switchTo}>{switchLabel}</Link>
            </Text>
          </Stack>
        </Paper>
      </div>
    </main>
  );
}
