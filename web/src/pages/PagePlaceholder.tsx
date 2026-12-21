import { Stack, Text, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { usePageTitle } from './usePageTitle';

interface PagePlaceholderProps {
  title: string;
  /** Номер задачи, в которой экран будет сделан по-настоящему. */
  task: string;
  children?: ReactNode;
}

/** Временная страница-заглушка: заголовок и пояснение. Заменяется в указанной задаче. */
export function PagePlaceholder({ title, task, children }: PagePlaceholderProps) {
  usePageTitle(title);
  return (
    <Stack gap="md">
      <Title order={1}>{title}</Title>
      <Text c="dimmed">Экран появится в задаче {task}.</Text>
      {children}
    </Stack>
  );
}
