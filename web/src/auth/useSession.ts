import { useContext, useSyncExternalStore } from 'react';
import { SessionContext } from './sessionContext';
import type { SessionStatus } from './sessionService';

export interface SessionValue {
  status: SessionStatus;
  isAuthenticated: boolean;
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
  const status = useSyncExternalStore(service.subscribe, service.getStatus);
  return {
    status,
    isAuthenticated: status === 'authenticated',
    signIn: service.signIn,
    signOut: service.signOut,
  };
}
