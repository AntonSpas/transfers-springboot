import { Text, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { Link } from 'react-router';
import { Brand } from '../layout/Brand';
import classes from './AuthPage.module.css';
import { usePageTitle } from './usePageTitle';

interface AuthPageProps {
  /** Название вкладки браузера. */
  title: string;
  /** Заголовок на экране (h1). */
  heading: string;
  lead: string;
  switchText: string;
  switchLabel: string;
  switchTo: string;
  children: ReactNode;
}

/** Общая оболочка входа и регистрации (без меню): по макету колонка без карточки, не шире 440 px. */
export function AuthPage({
  title,
  heading,
  lead,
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
        <div className={classes.intro}>
          <Title order={1}>{heading}</Title>
          <Text c="dimmed">{lead}</Text>
        </div>
        {children}
        <Text c="dimmed" className={classes.switch}>
          {switchText} <Link to={switchTo}>{switchLabel}</Link>
        </Text>
      </div>
    </main>
  );
}
