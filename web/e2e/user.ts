import { expect, type Browser, type BrowserContext, type Page } from '@playwright/test';
import { randomUUID } from 'node:crypto';

/** Действия пользователя через интерфейс, общие для сквозных тестов. */

export interface User {
  email: string;
  page: Page;
  context: BrowserContext;
}

/** Вымышленный пароль тестовых пользователей. */
const PASSWORD = 'E2e-test-password';

/** Переход по пункту главного меню (боковое на широком экране, нижнее на телефоне). */
export async function openSection(page: Page, name: 'Главная' | 'Перевод' | 'История') {
  await page
    .getByRole('navigation', { name: 'Основная навигация' })
    .getByRole('link', { name, exact: true })
    .click();
}

/** Новый пользователь в отдельном контексте браузера (свои cookie, как на другом устройстве). */
export async function registerUser(
  browser: Browser,
  role: string,
  firstName = 'Анна',
): Promise<User> {
  const context = await browser.newContext();
  const page = await context.newPage();
  // Адрес каждый раз новый: тесты можно повторять, не очищая базу.
  const email = `e2e-${role}-${randomUUID().slice(0, 8)}@example.test`;
  await page.goto('/register');
  await page.getByLabel('Имя').fill(firstName);
  await page.getByLabel('Фамилия').fill('Тестова');
  await page.getByLabel('Почта').fill(email);
  await page.getByLabel('Пароль', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Создать аккаунт' }).click();
  await expect(page.getByText('У вас пока нет счетов')).toBeVisible();
  return { email, page, context };
}

/** Открыть первый рублёвый счёт. */
export async function openRubAccount(page: Page) {
  await page.goto('/accounts/new');
  await page.getByRole('button', { name: 'Открыть счёт' }).click();
  await expect(mainBalance(page, '0,00 ₽')).toBeVisible();
}

/** Сумма на карточке счёта на главной. */
export function mainBalance(page: Page, money: string) {
  return page.getByRole('main').getByText(money, { exact: true }).first();
}

/** Строка списка переводов: строка таблицы на широком экране, карточка на телефоне. */
export function transferRow(page: Page, title: RegExp) {
  return page.getByRole('main').locator('tbody tr, li').filter({ hasText: title });
}

/** Пополнить единственный рублёвый счёт и вернуться на главную. */
export async function deposit(page: Page, amount: string) {
  await page.goto('/deposit');
  await page.getByLabel('Сумма, ₽').fill(amount);
  await page.getByRole('button', { name: /^Пополнить на/ }).click();
  await expect(page.getByText(/^Счёт пополнен на/)).toBeVisible();
  await page.getByRole('button', { name: 'Готово' }).click();
}

/** Перевод по почте получателя до экрана «Перевод выполнен». */
export async function sendTransfer(page: Page, email: string, amount: string) {
  await openSection(page, 'Перевод');
  // На десктоп-главной есть такая же форма: без ожидания поля заполнились бы в ней до смены страницы.
  await expect(page.getByRole('heading', { level: 1, name: 'Новый перевод' })).toBeVisible();
  await page.getByLabel('Почта получателя').fill(email);
  await expect(page.getByText('Счёт найден')).toBeVisible();
  await page.getByLabel('Сумма, ₽').fill(amount);
  await expect(page.getByRole('status', { name: 'Расчёт комиссии' })).toContainText('Спишется');
  await page.getByRole('button', { name: /^Отправить/ }).click();
  await expect(page.getByRole('heading', { name: 'Перевод выполнен' })).toBeVisible();
}
