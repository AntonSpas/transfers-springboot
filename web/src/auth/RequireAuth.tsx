import { useContext } from 'react';
import { Navigate, Outlet, useLocation } from 'react-router';
import { paths } from '../routes/paths';
import { AuthStubContext } from './authStubContext';

/** Защита маршрутов: без сессии отправляет на вход, запоминая, куда человек шёл (`state.from`). */
export function RequireAuth() {
  const { isAuthenticated } = useContext(AuthStubContext);
  const location = useLocation();
  if (!isAuthenticated) {
    return <Navigate to={paths.login} replace state={{ from: location }} />;
  }
  return <Outlet />;
}
