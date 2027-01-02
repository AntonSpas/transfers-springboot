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

export interface Registration extends Credentials {
  firstName: string;
  lastName: string;
}

/** `POST /auth/register`: создаёт пользователя и сразу даёт токен, как вход. */
export async function requestRegister(registration: Registration): Promise<string> {
  const result = await api.account.POST('/auth/register', { body: registration });
  return unwrap(result).accessToken;
}
