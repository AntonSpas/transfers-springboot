import { paths } from '../routes/paths';

export interface NavItem {
  to: string;
  label: string;
  /** Пункт активен только при точном совпадении адреса (для «Главной»). */
  exact?: boolean;
  /** Дополнительные адреса, на которых пункт тоже считается активным (разделы «Ещё»). */
  alsoActiveOn?: readonly string[];
}

/** Нижняя панель (до 1024 px): набор фиксированный, ничего не скрывается по ширине. */
export const mobileNavItems: readonly NavItem[] = [
  { to: paths.home, label: 'Главная', exact: true },
  { to: paths.transfer, label: 'Перевод' },
  { to: paths.history, label: 'История' },
  {
    to: paths.more,
    label: 'Ещё',
    alsoActiveOn: [paths.notifications, paths.profile, paths.deposit, paths.newAccount],
  },
];

/** Боковое меню (от 1024 px). Уведомления здесь отдельный пункт, профиль в меню пользователя. */
export const desktopNavItems: readonly NavItem[] = [
  { to: paths.home, label: 'Главная', exact: true },
  { to: paths.transfer, label: 'Перевод' },
  { to: paths.history, label: 'История' },
  { to: paths.notifications, label: 'Уведомления' },
];

function matchesPath(pathname: string, base: string): boolean {
  return pathname === base || pathname.startsWith(`${base}/`);
}

export function isNavItemActive(item: NavItem, pathname: string): boolean {
  if (item.exact === true) {
    return pathname === item.to;
  }
  return [item.to, ...(item.alsoActiveOn ?? [])].some((base) => matchesPath(pathname, base));
}
