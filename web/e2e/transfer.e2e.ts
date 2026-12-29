import { expect, test } from '@playwright/test';
import { mainBalance, openRubAccount, openSection, registerUser, transferRow } from './user';

/**
 * Основной сценарий: два пользователя, перевод по почте, что видит каждый, уведомления и возврат.
 * Суммы не зависят от настройки комиссии: проверяется то, что получил адресат, и то, что вернулось
 * отправителю после возврата (сумма вместе с комиссией).
 */
test('перевод по почте и возврат видны обоим пользователям', async ({ browser }) => {
  const recipient = await test.step('получатель регистрируется и открывает счёт', async () => {
    const user = await registerUser(browser, 'recipient');
    await openRubAccount(user.page);
    return user;
  });

  const sender = await test.step('отправитель регистрируется и пополняет счёт', async () => {
    const user = await registerUser(browser, 'sender');
    const { page } = user;
    await openRubAccount(page);
    await page.goto('/deposit');
    await page.getByLabel('Сумма, ₽').fill('1000');
    await page.getByRole('button', { name: /^Пополнить на/ }).click();
    await expect(page.getByText(/Счёт пополнен на 1\s000,00/)).toBeVisible();
    await page.getByRole('button', { name: 'Готово' }).click();
    await expect(mainBalance(page, '1 000,00 ₽')).toBeVisible();
    return user;
  });

  await test.step('после перезагрузки сессия восстанавливается по cookie', async () => {
    await sender.page.reload();
    await expect(mainBalance(sender.page, '1 000,00 ₽')).toBeVisible();
  });

  await test.step('перевод по почте получателя', async () => {
    const { page } = sender;
    await openSection(page, 'Перевод');
    await page.getByLabel('Почта получателя').fill(recipient.email);
    await expect(page.getByText('Счёт найден')).toBeVisible();
    await page.getByLabel('Сумма, ₽').fill('100');
    await page.getByRole('button', { name: /^Отправить/ }).click();
    await expect(page.getByRole('heading', { name: 'Перевод выполнен' })).toBeVisible();
  });

  await test.step('отправитель видит исходящий перевод', async () => {
    const { page } = sender;
    await openSection(page, 'История');
    const row = transferRow(page, /На счёт ·/);
    await expect(row).toContainText('−100,00 ₽');
    await expect(row).toContainText('Выполнен');
  });

  await test.step('получатель видит входящий перевод и деньги на счёте', async () => {
    const { page } = recipient;
    await openSection(page, 'История');
    // Чужие изменения страница сама не узнаёт: данные перечитываются при открытии заново.
    await page.goto('/history');
    await expect(transferRow(page, /Со счёта ·/)).toContainText('+100,00 ₽');
    await page.goto('/');
    await expect(mainBalance(page, '100,00 ₽')).toBeVisible();
  });

  await test.step('уведомления приходят обоим', async () => {
    // Формат суммы в тексте задаёт notification-service: «100 RUB», «100.00 RUB» и подобное.
    await sender.page.goto('/notifications');
    await expect(sender.page.getByText(/Перевод 100(\.0+)? RUB выполнен/)).toBeVisible();
    await recipient.page.goto('/notifications');
    await expect(recipient.page.getByText(/Вам поступил перевод 100(\.0+)? RUB/)).toBeVisible();
  });

  await test.step('отправитель возвращает перевод, деньги возвращаются', async () => {
    const { page } = sender;
    await openSection(page, 'История');
    await transferRow(page, /На счёт ·/)
      .getByRole('link')
      .click();
    await page.getByRole('button', { name: 'Вернуть перевод' }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Да, вернуть' }).click();
    await expect(
      page.getByRole('main').getByText('Возвращён', { exact: true }).first(),
    ).toBeVisible();
    await expect(page.getByRole('button', { name: 'Вернуть перевод' })).toBeHidden();
    await openSection(page, 'Главная');
    await expect(mainBalance(page, '1 000,00 ₽')).toBeVisible();
  });

  await test.step('получатель видит возврат: статус, баланс, уведомление', async () => {
    const { page } = recipient;
    await page.goto('/history');
    await expect(transferRow(page, /Со счёта ·/)).toContainText('Возвращён');
    await page.goto('/');
    await expect(mainBalance(page, '0,00 ₽')).toBeVisible();
    await page.goto('/notifications');
    await expect(page.getByText(/Перевод 100(\.0+)? RUB возвращён отправителю/)).toBeVisible();
  });

  await sender.context.close();
  await recipient.context.close();
});
