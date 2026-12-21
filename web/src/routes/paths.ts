/** Все адреса клиента в одном месте. Адреса API здесь не живут: они в src/api. */
export const paths = {
  login: '/login',
  register: '/register',
  home: '/',
  transfer: '/transfer',
  history: '/history',
  more: '/more',
  notifications: '/notifications',
  profile: '/profile',
  deposit: '/deposit',
  newAccount: '/accounts/new',
} as const;
