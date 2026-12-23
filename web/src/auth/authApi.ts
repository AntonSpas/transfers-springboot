import { api } from '../api/instance';
import { unwrap } from '../api/client';

export interface Credentials {
  email: string;
  password: string;
}

/** `POST /auth/login`: возвращает access-токен (refresh-токен сервер кладёт в HttpOnly cookie). */
export async function requestLogin(credentials: Credentials): Promise<string> {
  const result = await api.account.POST('/auth/login', { body: credentials });
  return unwrap(result).accessToken;
}

/** `POST /auth/register`: создаёт пользователя и сразу даёт токен, как вход. */
export async function requestRegister(credentials: Credentials): Promise<string> {
  const result = await api.account.POST('/auth/register', { body: credentials });
  return unwrap(result).accessToken;
}
