import { Button, PasswordInput, TextInput } from '@mantine/core';
import { useMutation } from '@tanstack/react-query';
import { useState, type SubmitEvent } from 'react';
import classes from '../pages/AuthPage.module.css';
import { requestLogin } from './authApi';
import { describeLoginFailure, type FormFailure } from './authErrors';
import { useSession } from './useSession';
import { validateEmail, validateLoginPassword } from './validation';

/** Форма входа. После успеха токен уходит в сессию, а переход на нужную страницу делает защита маршрутов. */
export function LoginForm() {
  const { signIn } = useSession();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [failure, setFailure] = useState<FormFailure>({});

  const login = useMutation({
    mutationFn: requestLogin,
    onSuccess: (accessToken, variables) => {
      signIn(accessToken, variables.email);
    },
    onError: (error) => {
      setFailure(describeLoginFailure(error));
    },
  });

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const trimmed = email.trim();
    const next: FormFailure = {};
    const emailError = validateEmail(trimmed);
    const passwordError = validateLoginPassword(password);
    if (emailError) {
      next.email = emailError;
    }
    if (passwordError) {
      next.password = passwordError;
    }
    setFailure(next);
    if (emailError || passwordError || login.isPending) {
      return;
    }
    login.mutate({ email: trimmed, password });
  }

  return (
    <form className={classes.form} onSubmit={handleSubmit} noValidate>
      {failure.banner ? (
        <div role="alert" className={classes.banner}>
          {failure.banner}
        </div>
      ) : null}
      <TextInput
        label="Почта"
        type="email"
        name="email"
        autoComplete="username"
        inputMode="email"
        value={email}
        error={failure.email}
        onChange={(event) => {
          setEmail(event.currentTarget.value);
        }}
      />
      <PasswordInput
        label="Пароль"
        name="password"
        autoComplete="current-password"
        value={password}
        error={failure.password}
        onChange={(event) => {
          setPassword(event.currentTarget.value);
        }}
      />
      <Button type="submit" size="lg" loading={login.isPending}>
        Войти
      </Button>
    </form>
  );
}
