import { Button, Stack, Text, Title } from '@mantine/core';
import { useNavigate } from 'react-router';
import { paths } from '../routes/paths';
import { ThemeSwitcher } from '../theme/ThemeSwitcher';
import { usePageTitle } from './usePageTitle';

export function ProfilePage() {
  usePageTitle('Профиль');
  const navigate = useNavigate();
  return (
    <Stack gap="lg" maw={480}>
      <Title order={1}>Профиль</Title>
      <Stack gap="xs">
        <Text fw={500}>Тема оформления</Text>
        <ThemeSwitcher />
      </Stack>
      {/* Заглушка: настоящий выход (POST /auth/logout) появится в задаче 2.7. */}
      <Button
        variant="default"
        onClick={() => {
          void navigate(paths.login);
        }}
      >
        Выйти
      </Button>
    </Stack>
  );
}
