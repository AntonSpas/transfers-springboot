import { Navigate, Outlet, useLocation } from 'react-router';
import { returnTarget } from './returnTarget';
import { useSession } from './useSession';

/** Экраны входа и регистрации нужны только гостю: вошедшего отправляет туда, откуда его позвали. */
export function GuestOnly() {
  const { isAuthenticated } = useSession();
  const location = useLocation();
  if (isAuthenticated) {
    return <Navigate to={returnTarget(location.state)} replace />;
  }
  return <Outlet />;
}
