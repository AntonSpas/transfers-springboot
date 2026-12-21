import { Anchor, Stack, Text, Title } from '@mantine/core';
import { Link } from 'react-router';
import { paths } from '../routes/paths';
import { usePageTitle } from './usePageTitle';

export function NotFoundPage() {
  usePageTitle('Страница не найдена');
  return (
    <Stack gap="md" p="xl">
      <Title order={1}>Страница не найдена</Title>
      <Text c="dimmed">Проверьте адрес или вернитесь на главную.</Text>
      <Anchor component={Link} to={paths.home}>
        На главную
      </Anchor>
    </Stack>
  );
}
