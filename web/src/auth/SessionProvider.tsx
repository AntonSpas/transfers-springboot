import { Center, Loader } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useSyncExternalStore, type ReactNode } from 'react';
import { SessionContext } from './sessionContext';
import type { SessionService } from './sessionService';

interface SessionProviderProps {
  service: SessionService;
  children: ReactNode;
}

/**
 * Восстанавливает сессию при старте (`POST /auth/refresh` по cookie). Пока идёт проверка, показывает
 * загрузку, а не форму входа: иначе вошедший человек видел бы мигание экрана входа при каждой перезагрузке.
 * Когда сессия кончается (выход или отказ в обновлении), кэш запросов очищается: данные прошлого пользователя
 * не должны остаться в памяти.
 */
export function SessionProvider({ service, children }: SessionProviderProps) {
  const queryClient = useQueryClient();
  const { status } = useSyncExternalStore(service.subscribe, service.getSnapshot);

  useEffect(() => {
    void service.restore();
  }, [service]);

  useEffect(
    () =>
      service.onEnded(() => {
        queryClient.clear();
      }),
    [service, queryClient],
  );

  return (
    <SessionContext value={service}>
      {status === 'restoring' ? (
        <Center mih="100dvh" role="status" aria-label="Загрузка">
          <Loader />
        </Center>
      ) : (
        children
      )}
    </SessionContext>
  );
}
