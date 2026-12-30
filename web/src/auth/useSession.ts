import { useContext, useSyncExternalStore } from 'react';
import { SessionContext } from './sessionContext';
import type { EndReason, SessionStatus } from './sessionService';

export interface SessionValue {
  status: SessionStatus;
  isAuthenticated: boolean;
  /** Почему сессии нет: вышел сам или сессия истекла. */
  endReason: EndReason | undefined;
  /** Принять access-токен после входа или регистрации (экраны входа, задача 2.7). */
  signIn: (accessToken: string) => void;
  /** Выход: `POST /auth/logout`, очистка токена и кэша запросов. */
  signOut: () => Promise<void>;
}

export function useSession(): SessionValue {
  const service = useContext(SessionContext);
  if (service === undefined) {
    throw new Error('useSession вызван вне SessionProvider');
  }
  const { status, endReason } = useSyncExternalStore(service.subscribe, service.getSnapshot);
  return {
    status,
    isAuthenticated: status === 'authenticated',
    endReason,
    signIn: service.signIn,
    signOut: service.signOut,
  };
}
