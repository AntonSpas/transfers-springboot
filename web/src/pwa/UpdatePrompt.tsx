import { Button, Group, Paper, Text } from '@mantine/core';
import { useRegisterSW } from 'virtual:pwa-register/react';
import classes from './UpdatePrompt.module.css';

/** Проверить, не вышла ли новая версия, когда человек возвращается в приложение. */
function checkOnReturn(registration: ServiceWorkerRegistration | undefined) {
  if (registration === undefined) {
    return;
  }
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') {
      // Нет связи: проверим в следующий раз.
      registration.update().catch(() => undefined);
    }
  });
}

/**
 * Регистрирует service worker и предлагает перейти на новую версию. Без согласия страница не
 * перезагружается: посреди перевода это было бы опасно. Сессия после перезагрузки восстанавливается
 * по cookie, повторный вход не нужен.
 */
export function UpdatePrompt() {
  const {
    needRefresh: [needRefresh, setNeedRefresh],
    updateServiceWorker,
  } = useRegisterSW({
    onRegisteredSW: (_url, registration) => {
      checkOnReturn(registration);
    },
  });

  if (!needRefresh) {
    return null;
  }

  return (
    <Paper className={classes.prompt} role="status" withBorder shadow="md" radius="md" p="md">
      <Text fw={600}>Доступна новая версия</Text>
      <Text size="sm" c="var(--app-text-secondary)">
        Страница перезагрузится, незаполненная до конца форма очистится.
      </Text>
      <Group mt="sm" gap="sm">
        <Button
          onClick={() => {
            void updateServiceWorker(true);
          }}
        >
          Обновить
        </Button>
        <Button
          variant="default"
          onClick={() => {
            setNeedRefresh(false);
          }}
        >
          Позже
        </Button>
      </Group>
    </Paper>
  );
}
