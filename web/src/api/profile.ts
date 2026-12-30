import { queryOptions, useQuery } from '@tanstack/react-query';
import { unwrap } from './client';
import { api } from './instance';

/** `GET /auth/me`: почта, имя и фамилия вошедшего. За сессию не меняются; кэш чистится при её конце. */
export const profileQueryOptions = queryOptions({
  queryKey: ['me'] as const,
  queryFn: async () => unwrap(await api.account.GET('/auth/me')),
  staleTime: Infinity,
});

export interface ProfileView {
  email: string | undefined;
  /** `undefined`, пока профиль не загружен, и у пользователей, заведённых до появления имени. */
  firstName: string | undefined;
  fullName: string | undefined;
}

/** Профиль для показа на экранах. Ошибка загрузки не мешает работе: вместо имени остаётся общая подпись. */
export function useProfile(): ProfileView {
  const { data } = useQuery(profileQueryOptions);
  const firstName = data?.firstName ?? undefined;
  const lastName = data?.lastName ?? undefined;
  return {
    email: data?.email,
    firstName,
    fullName:
      firstName === undefined || lastName === undefined ? undefined : `${firstName} ${lastName}`,
  };
}
