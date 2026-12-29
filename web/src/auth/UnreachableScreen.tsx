import { Button, Center, Stack, Text, Title } from '@mantine/core';
import { useEffect, useState } from 'react';
import { Brand } from '../layout/Brand';

interface UnreachableScreenProps {
  onRetry: () => Promise<void>;
}

/**
 * Показывается, когда при старте не удалось проверить сессию. Повторяет проверку по кнопке и сам,
 * когда браузер сообщает, что сеть вернулась.
 */
export function UnreachableScreen({ onRetry }: UnreachableScreenProps) {
  const [retrying, setRetrying] = useState(false);

  async function retry() {
    setRetrying(true);
    await onRetry();
    setRetrying(false);
  }

  useEffect(() => {
    const onOnline = () => {
      void onRetry();
    };
    window.addEventListener('online', onOnline);
    return () => {
      window.removeEventListener('online', onOnline);
    };
  }, [onRetry]);

  return (
    <Center component="main" mih="100dvh" p="lg">
      <Stack align="center" gap="md" maw={360} ta="center">
        <Brand />
        <Title order={1} size="h3">
          Нет связи с сервером
        </Title>
        <Text c="var(--app-text-secondary)">
          Не удалось проверить вход. Проверьте подключение к сети и повторите.
        </Text>
        <Button
          size="md"
          loading={retrying}
          onClick={() => {
            void retry();
          }}
        >
          Повторить
        </Button>
      </Stack>
    </Center>
  );
}
