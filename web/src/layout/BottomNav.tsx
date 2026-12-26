import { Link, useLocation } from 'react-router';
import classes from './BottomNav.module.css';
import { isNavItemActive, mobileNavItems } from './navItems';

/** Нижняя панель для экранов уже 1024 px: Главная, Перевод, История, Ещё. */
export function BottomNav() {
  const { pathname } = useLocation();
  return (
    <nav className={classes.bar} aria-label="Основная навигация">
      {mobileNavItems.map((item) => {
        const active = isNavItemActive(item, pathname);
        return (
          <Link
            key={item.to}
            to={item.to}
            className={classes.item}
            data-active={active || undefined}
            aria-current={active ? 'page' : undefined}
          >
            {item.label}
          </Link>
        );
      })}
    </nav>
  );
}
