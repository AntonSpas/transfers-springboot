import { useContext, useSyncExternalStore } from 'react';
import { SessionContext } from './sessionContext';
import type { EndReason, SessionStatus } from './sessionService';

export interface SessionValue {
  status: SessionStatus;
  isAuthenticated: boolean;
  /** Почта текущего входа, если известна (только после входа в этой вкладке). */
  email: string | undefined;
  /** Почему сессии нет: вышел сам или сессия истекла. */
  endReason: EndReason | undefined;
  /** Принять access-токен после входа или регистрации (экраны входа, задача 2.7). */
  signIn: (accessToken: string, email?: string) => void;
  /** Выход: `POST /auth/logout`, очистка токена и кэша запросов. */
  signOut: () => Promise<void>;
}

export function useSession(): SessionValue {
  const service = useContext(SessionContext);
  if (service === undefined) {
    throw new Error('useSession вызван вне SessionProvider');
  }
  const { status, email, endReason } = useSyncExternalStore(service.subscribe, service.getSnapshot);
  return {
    status,
    isAuthenticated: status === 'authenticated',
    email,
    endReason,
    signIn: service.signIn,
    signOut: service.signOut,
  };
}
