import { Button, Stack, Text, Title } from '@mantine/core';
import { Navigate, useNavigate } from 'react-router';
import { useIsDesktop } from '../layout/useIsDesktop';
import { paths } from '../routes/paths';
import { ThemeSwitcher } from '../theme/ThemeSwitcher';
import { usePageTitle } from './usePageTitle';

export function ProfilePage() {
  usePageTitle('Профиль');
  const navigate = useNavigate();
  const isDesktop = useIsDesktop();
  // На десктопе отдельной страницы профиля нет: тема и пользователь уже в боковом меню.
  if (isDesktop) {
    return <Navigate to={paths.home} replace />;
  }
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
