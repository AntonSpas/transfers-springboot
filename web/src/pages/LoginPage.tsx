import { paths } from '../routes/paths';
import { AuthPage } from './AuthPage';

export function LoginPage() {
  return (
    <AuthPage
      title="Вход"
      task="2.7"
      switchText="Нет аккаунта?"
      switchLabel="Создать"
      switchTo={paths.register}
    />
  );
}
