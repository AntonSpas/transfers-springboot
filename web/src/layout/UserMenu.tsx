import { Menu, UnstyledButton } from '@mantine/core';
import { useSession } from '../auth/useSession';
import { Chevron } from './Chevron';
import classes from './UserMenu.module.css';

/** Карточка пользователя внизу бокового меню; открывает меню с пунктом «Выйти» (страницы профиля на десктопе нет: имя и почта видны в самой карточке, тема переключается выше). */
export function UserMenu() {
  const { email, signOut } = useSession();
  return (
    <Menu position="top-start" width="target" withinPortal>
      <Menu.Target>
        <UnstyledButton className={classes.card} aria-label="Меню пользователя">
          <span className={classes.text}>
            <span className={classes.name}>Пользователь</span>
            {/* Почту бэкенд не отдаёт: она известна только после входа в этой вкладке. */}
            {email === undefined ? null : <span className={classes.email}>{email}</span>}
          </span>
          <Chevron direction="down" />
        </UnstyledButton>
      </Menu.Target>
      <Menu.Dropdown>
        <Menu.Item
          onClick={() => {
            void signOut();
          }}
        >
          Выйти
        </Menu.Item>
      </Menu.Dropdown>
    </Menu>
  );
}
