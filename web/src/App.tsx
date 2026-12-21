import {
  Alert,
  Button,
  Container,
  Paper,
  PasswordInput,
  Stack,
  Text,
  TextInput,
  Title,
} from '@mantine/core';
import { ThemeSwitcher } from './theme/ThemeSwitcher';

/** Временный экран проверки темы; в задаче 2.3 заменяется раскладкой и маршрутами. */
export function App() {
  return (
    <Container size={480} py="xl">
      <Stack gap="lg">
        <Title order={1}>Переводы</Title>
        <ThemeSwitcher />
        <Paper withBorder p="lg" radius="lg">
          <Stack gap="md">
            <Text c="dimmed">Баланс</Text>
            <Text className="app-amount" fz={34} fw={700}>
              12 345,67 ₽
            </Text>
            <TextInput label="Почта" placeholder="name@example.com" />
            <PasswordInput label="Пароль" />
            <Button>Войти</Button>
            <Button variant="default">Отмена</Button>
            <Alert
              variant="outline"
              title="Ошибка"
              styles={{
                root: {
                  backgroundColor: 'var(--app-error-bg)',
                  borderColor: 'var(--app-error-border)',
                  color: 'var(--app-error-text)',
                },
                title: { color: 'var(--app-error-text)' },
              }}
            >
              Неверная почта или пароль
            </Alert>
          </Stack>
        </Paper>
      </Stack>
    </Container>
  );
}
