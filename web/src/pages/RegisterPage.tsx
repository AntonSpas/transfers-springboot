import { paths } from '../routes/paths';
import { AuthPage } from './AuthPage';

export function RegisterPage() {
  return (
    <AuthPage
      title="Регистрация"
      task="2.7"
      switchText="Уже есть аккаунт?"
      switchLabel="Войти"
      switchTo={paths.login}
    />
  );
}
