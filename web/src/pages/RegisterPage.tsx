import { RegisterForm } from '../auth/RegisterForm';
import { paths } from '../routes/paths';
import { AuthPage } from './AuthPage';

export function RegisterPage() {
  return (
    <AuthPage
      title="Регистрация"
      heading="Создать аккаунт"
      lead="Почта нужна для входа и чтобы вам могли отправлять переводы."
      switchText="Уже есть аккаунт?"
      switchLabel="Войти"
      switchTo={paths.login}
    >
      <RegisterForm />
    </AuthPage>
  );
}
