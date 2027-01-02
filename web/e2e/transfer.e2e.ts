import { expect, test } from '@playwright/test';
import {
  deposit,
  mainBalance,
  openRubAccount,
  openSection,
  registerUser,
  sendTransfer,
  transferRow,
} from './user';

/**
 * Основной сценарий: два пользователя, перевод по почте, что видит каждый, уведомления и возврат.
 * Суммы не зависят от настройки комиссии: проверяется то, что получил адресат, и то, что вернулось
 * отправителю после возврата (сумма вместе с комиссией).
 */
test('перевод по почте и возврат видны обоим пользователям', async ({ browser }) => {
  const recipient = await test.step('получатель регистрируется и открывает счёт', async () => {
    const user = await registerUser(browser, 'recipient', 'Борис');
    await openRubAccount(user.page);
    return user;
  });

  const sender = await test.step('отправитель регистрируется и пополняет счёт', async () => {
    const user = await registerUser(browser, 'sender');
    const { page } = user;
    await openRubAccount(page);
    await deposit(page, '1000');
    await expect(mainBalance(page, '1 000,00 ₽')).toBeVisible();
    return user;
  });

  await test.step('после перезагрузки сессия восстанавливается по cookie', async () => {
    await sender.page.reload();
    await expect(mainBalance(sender.page, '1 000,00 ₽')).toBeVisible();
  });

  await test.step('перевод по почте получателя', async () => {
    await sendTransfer(sender.page, recipient.email, '100');
    // Другой стороне показывается только имя с первой буквой фамилии.
    await expect(sender.page.getByText(`Борис Т. · ${recipient.email}`)).toBeVisible();
  });

  await test.step('отправитель видит исходящий перевод', async () => {
    const { page } = sender;
    await openSection(page, 'История');
    const row = transferRow(page, /Борис Т\./);
    await expect(row).toContainText('−100,00 ₽');
    await expect(row).toContainText('Выполнен');
  });

  await test.step('получатель видит входящий перевод и деньги на счёте', async () => {
    const { page } = recipient;
    await openSection(page, 'История');
    // Открытие страницы заново читает данные сразу, без ожидания автообновления.
    await page.goto('/history');
    await expect(transferRow(page, /Анна Т\./)).toContainText('+100,00 ₽');
    await page.goto('/');
    await expect(mainBalance(page, '100,00 ₽')).toBeVisible();
  });

  await test.step('уведомления приходят обоим', async () => {
    // Сумму в тексте форматирует notification-service: «100,00 ₽» с неразрывным пробелом.
    await sender.page.goto('/notifications');
    await expect(sender.page.getByText(/Перевод 100,00\s₽ выполнен/)).toBeVisible();
    await recipient.page.goto('/notifications');
    await expect(recipient.page.getByText(/Вам поступил перевод 100,00\s₽/)).toBeVisible();
  });

  await test.step('отправитель возвращает перевод, деньги возвращаются', async () => {
    const { page } = sender;
    await openSection(page, 'История');
    await transferRow(page, /Борис Т\./)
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
    await page.goto('/notifications');
    await expect(page.getByText(/Вы вернули перевод 100,00\s₽/)).toBeVisible();
  });

  await test.step('получатель видит возврат: статус, баланс, уведомление', async () => {
    const { page } = recipient;
    await page.goto('/history');
    await expect(transferRow(page, /Анна Т\./)).toContainText('Возвращён');
    await page.goto('/');
    await expect(mainBalance(page, '0,00 ₽')).toBeVisible();
    await page.goto('/notifications');
    await expect(page.getByText(/Перевод 100,00\s₽ возвращён отправителю/)).toBeVisible();
  });

  await sender.context.close();
  await recipient.context.close();
});
