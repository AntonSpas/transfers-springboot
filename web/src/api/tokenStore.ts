/**
 * Единая точка, через которую в запросы попадает access-токен. Токен живёт только в памяти этого объекта:
 * не в localStorage, не в sessionStorage и не в cookie (план стадии 2, п. 1). После перезагрузки страницы
 * сессия восстанавливается вызовом POST /auth/refresh (задача 2.6). Токен нигде не логируется.
 */
export interface TokenStore {
  get(): string | undefined;
  set(token: string): void;
  clear(): void;
}

export function createTokenStore(): TokenStore {
  let token: string | undefined;
  return {
    get: () => token,
    set: (value) => {
      token = value;
    },
    clear: () => {
      token = undefined;
    },
  };
}
