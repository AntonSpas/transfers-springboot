import { Menu, UnstyledButton } from '@mantine/core';
import { useProfile } from '../api/profile';
import { useSession } from '../auth/useSession';
import { Chevron } from './Chevron';
import classes from './UserMenu.module.css';

/** Карточка пользователя внизу бокового меню; открывает меню с пунктом «Выйти» (страницы профиля на десктопе нет: имя и почта видны в самой карточке, тема переключается выше). */
export function UserMenu() {
  const { signOut } = useSession();
  const { email, fullName } = useProfile();
  return (
    <Menu position="top-start" width="target" withinPortal>
      <Menu.Target>
        <UnstyledButton className={classes.card} aria-label="Меню пользователя">
          <span className={classes.text}>
            <span className={classes.name}>{fullName ?? 'Пользователь'}</span>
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
