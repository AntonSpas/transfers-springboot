import { LoginForm } from '../auth/LoginForm';
import { paths } from '../routes/paths';
import { AuthPage } from './AuthPage';

export function LoginPage() {
  return (
    <AuthPage
      title="Вход"
      heading="С возвращением"
      lead="Войдите, чтобы увидеть счета и переводы."
      switchText="Нет аккаунта?"
      switchLabel="Создать"
      switchTo={paths.register}
    >
      <LoginForm />
    </AuthPage>
  );
}
