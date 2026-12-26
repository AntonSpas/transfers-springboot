import { Navigate, Outlet, useLocation } from 'react-router';
import { paths } from '../routes/paths';
import { useSession } from './useSession';

/**
 * Защита маршрутов: без сессии отправляет на вход. Если сессия истекла, запоминает страницу (`state.from`),
 * чтобы после входа вернуть на неё; после явного выхода возвращать некуда.
 */
export function RequireAuth() {
  const { isAuthenticated, endReason } = useSession();
  const location = useLocation();
  if (!isAuthenticated) {
    const from = endReason === 'signed-out' ? undefined : location;
    return <Navigate to={paths.login} replace state={from ? { from } : undefined} />;
  }
  return <Outlet />;
}
