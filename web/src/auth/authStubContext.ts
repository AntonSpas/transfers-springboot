import { createContext } from 'react';

export interface AuthStubValue {
  isAuthenticated: boolean;
}

/**
 * Заглушка сессии до задачи 2.6: по умолчанию пользователь «вошёл», чтобы можно было смотреть экраны.
 * Тесты подставляют `isAuthenticated: false`. В 2.6 заменяется реальной сессией.
 */
export const AuthStubContext = createContext<AuthStubValue>({ isAuthenticated: true });
