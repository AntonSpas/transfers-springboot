import { Link, useLocation } from 'react-router';
import { ThemeSwitcher } from '../theme/ThemeSwitcher';
import { Brand } from './Brand';
import { desktopNavItems, isNavItemActive } from './navItems';
import classes from './SideNav.module.css';
import { UserMenu } from './UserMenu';

/** Боковое меню для экранов от 1024 px: пункты, внизу переключатель темы и меню пользователя. */
export function SideNav() {
  const { pathname } = useLocation();
  return (
    <aside className={classes.side}>
      <div className={classes.brand}>
        <Brand />
      </div>
      <nav className={classes.nav} aria-label="Основная навигация">
        {desktopNavItems.map((item) => {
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
      <div className={classes.footer}>
        <ThemeSwitcher compact />
        <UserMenu />
      </div>
    </aside>
  );
}
