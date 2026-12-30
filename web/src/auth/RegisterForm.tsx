import { Button, PasswordInput, TextInput } from '@mantine/core';
import { useMutation } from '@tanstack/react-query';
import { useState, type SubmitEvent } from 'react';
import classes from '../pages/AuthPage.module.css';
import { requestRegister } from './authApi';
import { describeRegisterFailure, type FormFailure } from './authErrors';
import { useSession } from './useSession';
import {
  DIFFERENT_ALPHABETS,
  normalizeName,
  sameAlphabet,
  validateEmail,
  validateName,
  validateNewPassword,
} from './validation';

/** Форма регистрации: после успеха человек сразу входит (бэкенд выдаёт токен вместе с созданием пользователя). */
export function RegisterForm() {
  const { signIn } = useSession();
  const [firstName, setFirstName] = useState('');
  const [lastName, setLastName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [failure, setFailure] = useState<FormFailure>({});

  const register = useMutation({
    mutationFn: requestRegister,
    onSuccess: (accessToken) => {
      signIn(accessToken);
    },
    onError: (error) => {
      setFailure(describeRegisterFailure(error));
    },
  });

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const trimmed = email.trim();
    const names = { firstName: normalizeName(firstName), lastName: normalizeName(lastName) };
    const next: FormFailure = {};
    const firstNameError = validateName(names.firstName, 'Введите имя');
    let lastNameError = validateName(names.lastName, 'Введите фамилию');
    if (!firstNameError && !lastNameError && !sameAlphabet(names.firstName, names.lastName)) {
      lastNameError = DIFFERENT_ALPHABETS;
    }
    if (firstNameError) {
      next.firstName = firstNameError;
    }
    if (lastNameError) {
      next.lastName = lastNameError;
    }
    const emailError = validateEmail(trimmed);
    const passwordError = validateNewPassword(password);
    if (emailError) {
      next.email = emailError;
    }
    if (passwordError) {
      next.password = passwordError;
    }
    setFailure(next);
    if (Object.keys(next).length > 0 || register.isPending) {
      return;
    }
    register.mutate({ ...names, email: trimmed, password });
  }

  return (
    <form className={classes.form} onSubmit={handleSubmit} noValidate>
      {failure.banner ? (
        <div role="alert" className={classes.banner}>
          {failure.banner}
        </div>
      ) : null}
      <TextInput
        label="Имя"
        name="given-name"
        autoComplete="given-name"
        value={firstName}
        error={failure.firstName}
        onChange={(event) => {
          setFirstName(event.currentTarget.value);
        }}
      />
      <TextInput
        label="Фамилия"
        name="family-name"
        autoComplete="family-name"
        value={lastName}
        error={failure.lastName}
        onChange={(event) => {
          setLastName(event.currentTarget.value);
        }}
      />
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
        name="new-password"
        autoComplete="new-password"
        description="От 8 до 72 символов"
        value={password}
        error={failure.password}
        onChange={(event) => {
          setPassword(event.currentTarget.value);
        }}
      />
      <Button type="submit" size="lg" loading={register.isPending}>
        Создать аккаунт
      </Button>
    </form>
  );
}
