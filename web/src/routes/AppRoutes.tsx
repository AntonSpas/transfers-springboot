import { Route, Routes } from 'react-router';
import { GuestOnly } from '../auth/GuestOnly';
import { RequireAuth } from '../auth/RequireAuth';
import { AppLayout } from '../layout/AppLayout';
import { DepositPage } from '../pages/DepositPage';
import { HistoryPage } from '../pages/HistoryPage';
import { HomePage } from '../pages/HomePage';
import { LoginPage } from '../pages/LoginPage';
import { MorePage } from '../pages/MorePage';
import { NewAccountPage } from '../pages/NewAccountPage';
import { NotFoundPage } from '../pages/NotFoundPage';
import { NotificationsPage } from '../pages/NotificationsPage';
import { ProfilePage } from '../pages/ProfilePage';
import { RegisterPage } from '../pages/RegisterPage';
import { TransferDetailsPage } from '../pages/TransferDetailsPage';
import { TransferPage } from '../pages/TransferPage';
import { paths } from './paths';

/** Таблица маршрутов. Роутер (Browser или Memory) подключается снаружи, чтобы тесты могли подменять его. */
export function AppRoutes() {
  return (
    <Routes>
      <Route element={<GuestOnly />}>
        <Route path={paths.login} element={<LoginPage />} />
        <Route path={paths.register} element={<RegisterPage />} />
      </Route>
      <Route element={<RequireAuth />}>
        <Route element={<AppLayout />}>
          <Route path={paths.home} element={<HomePage />} />
          <Route path={paths.transfer} element={<TransferPage />} />
          <Route path={paths.history} element={<HistoryPage />} />
          <Route path={paths.transferDetails} element={<TransferDetailsPage />} />
          <Route path={paths.more} element={<MorePage />} />
          <Route path={paths.notifications} element={<NotificationsPage />} />
          <Route path={paths.profile} element={<ProfilePage />} />
          <Route path={paths.deposit} element={<DepositPage />} />
          <Route path={paths.newAccount} element={<NewAccountPage />} />
        </Route>
      </Route>
      <Route path="*" element={<NotFoundPage />} />
    </Routes>
  );
}
