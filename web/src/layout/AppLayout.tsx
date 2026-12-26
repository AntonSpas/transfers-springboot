import { Outlet } from 'react-router';
import classes from './AppLayout.module.css';
import { BottomNav } from './BottomNav';
import { SideNav } from './SideNav';
import { useIsDesktop } from './useIsDesktop';

/**
 * Каркас защищённых страниц: боковое меню от 1024 px, иначе нижняя панель.
 * Контент центрируется и не шире 1440 px.
 */
export function AppLayout() {
  const isDesktop = useIsDesktop();
  return (
    <div className={classes.root} data-layout={isDesktop ? 'desktop' : 'mobile'}>
      <a className={classes.skip} href="#content">
        Перейти к содержимому
      </a>
      {isDesktop ? <SideNav /> : null}
      <div className={classes.body}>
        <main id="content" className={classes.content} tabIndex={-1}>
          <Outlet />
        </main>
      </div>
      {isDesktop ? null : <BottomNav />}
    </div>
  );
}
