import { Menu, UnstyledButton } from '@mantine/core';
import { Link, useNavigate } from 'react-router';
import { paths } from '../routes/paths';
import { Chevron } from './Chevron';
import classes from './UserMenu.module.css';

/** Данные пользователя до появления сессии (задача 2.6); реальные придут из токена или API. */
const stubUser = { name: 'Пользователь', email: 'user@example.com' };

/** Карточка пользователя внизу бокового меню; открывает меню «Профиль», «Выйти». */
export function UserMenu() {
  const navigate = useNavigate();
  return (
    <Menu position="top-start" width="target" withinPortal>
      <Menu.Target>
        <UnstyledButton className={classes.card} aria-label="Меню пользователя">
          <span className={classes.text}>
            <span className={classes.name}>{stubUser.name}</span>
            <span className={classes.email}>{stubUser.email}</span>
          </span>
          <Chevron direction="down" />
        </UnstyledButton>
      </Menu.Target>
      <Menu.Dropdown>
        <Menu.Item component={Link} to={paths.profile}>
          Профиль
        </Menu.Item>
        {/* Заглушка: настоящий выход (POST /auth/logout) появится в задаче 2.7. */}
        <Menu.Item
          onClick={() => {
            void navigate(paths.login);
          }}
        >
          Выйти
        </Menu.Item>
      </Menu.Dropdown>
    </Menu>
  );
}
