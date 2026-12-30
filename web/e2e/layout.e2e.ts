import { expect, test, type Locator, type Page } from '@playwright/test';
import { deposit, openRubAccount, registerUser, sendTransfer, transferRow } from './user';

/**
 * Матрица ширин и тем: короткие проходы по страницам с настоящими данными. Проверяется то, что ломается
 * от ширины и темы: горизонтальная прокрутка, предел ширины контента, вид меню, цвет фона.
 * Как это выглядит, тест не судит: снимки главной приложены к отчёту, их можно сравнить с макетами.
 */
const WIDTHS = [390, 1280, 1536, 1920, 2560] as const;
const THEMES = [
  { scheme: 'light', background: 'rgb(243, 246, 248)' },
  { scheme: 'dark', background: 'rgb(11, 15, 20)' },
] as const;

/** С этой ширины боковое меню вместо нижней панели. */
const DESKTOP_WIDTH = 1024;
const CONTENT_MAX_WIDTH = 1440;

async function expectNoHorizontalScroll(page: Page, where: string) {
  // Строкой: код выполняется в браузере, а типов DOM у тестов (окружение Node) нет.
  const extra = await page.evaluate<number>(
    'document.documentElement.scrollWidth - document.documentElement.clientWidth',
  );
  expect.soft(extra, `горизонтальная прокрутка: ${where}`).toBeLessThanOrEqual(0);
}

async function widthOf(locator: Locator): Promise<number> {
  const box = await locator.boundingBox();
  return box?.width ?? Number.NaN;
}

test('страницы входа на всех ширинах и в обеих темах', async ({ page }) => {
  for (const { scheme, background } of THEMES) {
    await page.emulateMedia({ colorScheme: scheme });
    for (const width of WIDTHS) {
      await page.setViewportSize({ width, height: 900 });
      for (const path of ['/login', '/register']) {
        const where = `${path}, ${String(width)} px, ${scheme}`;
        await page.goto(path);
        await expect(page.getByLabel('Почта')).toBeVisible();
        await expectNoHorizontalScroll(page, where);
        await expect.soft(page.locator('body'), where).toHaveCSS('background-color', background);
        // Поле не растягивается вместе с окном: колонка входа не шире 440 px.
        expect.soft(await widthOf(page.getByLabel('Почта')), where).toBeLessThanOrEqual(440);
      }
    }
  }
});

test('страницы с данными на всех ширинах и в обеих темах', async ({ browser }, testInfo) => {
  const recipient = await registerUser(browser, 'layout-to', 'Борис');
  await openRubAccount(recipient.page);
  const sender = await registerUser(browser, 'layout-from');
  const { page } = sender;
  await openRubAccount(page);
  await deposit(page, '1000');
  await sendTransfer(page, recipient.email, '100');

  await page.goto('/history');
  const detailsPath = await transferRow(page, /Борис Т\./)
    .getByRole('link')
    .getAttribute('href');
  expect(detailsPath).not.toBeNull();

  const main = page.getByRole('main');
  // Страница и то, чего дождаться перед измерением: без данных прокрутку не проверить.
  const pages: [path: string, ready: Locator][] = [
    ['/', transferRow(page, /Борис Т\./)],
    ['/transfer', page.getByLabel('Почта получателя')],
    ['/history', transferRow(page, /Борис Т\./)],
    ['/history?tab=operations', main.getByRole('listitem').or(main.locator('tbody tr')).first()],
    [detailsPath ?? '', page.getByRole('button', { name: 'Вернуть перевод' })],
    ['/notifications', page.getByText(/Перевод 100(\.0+)? RUB выполнен/)],
    ['/deposit', page.getByLabel('Сумма, ₽')],
    ['/accounts/new', page.getByRole('button', { name: 'Открыть счёт' })],
  ];
  const mobileOnly: [path: string, ready: Locator][] = [
    ['/more', main.getByRole('link', { name: /Профиль и тема/ })],
    // Почты здесь не ждём: она хранится только в памяти и после перезагрузки страницы неизвестна.
    ['/profile', page.getByRole('button', { name: 'Выйти' })],
  ];

  for (const { scheme, background } of THEMES) {
    await page.emulateMedia({ colorScheme: scheme });
    for (const width of WIDTHS) {
      await test.step(`${String(width)} px, ${scheme}`, async () => {
        await page.setViewportSize({ width, height: 900 });
        const desktop = width >= DESKTOP_WIDTH;
        for (const [path, ready] of desktop ? pages : [...pages, ...mobileOnly]) {
          const where = `${path}, ${String(width)} px, ${scheme}`;
          await page.goto(path);
          await expect(ready, where).toBeVisible();
          await expectNoHorizontalScroll(page, where);
          expect.soft(await widthOf(main), where).toBeLessThanOrEqual(CONTENT_MAX_WIDTH);
          await expect.soft(page.locator('body'), where).toHaveCSS('background-color', background);
        }

        const menu = page.getByRole('navigation', { name: 'Основная навигация' });
        // «Ещё» есть только в нижней панели, «Уведомления» только в боковом меню.
        await expect.soft(menu.getByRole('link', { name: 'Ещё' })).toHaveCount(desktop ? 0 : 1);
        await expect
          .soft(menu.getByRole('link', { name: 'Уведомления' }))
          .toHaveCount(desktop ? 1 : 0);

        await page.goto('/');
        await expect(transferRow(page, /Борис Т\./)).toBeVisible();
        await testInfo.attach(`главная ${String(width)} ${scheme}`, {
          body: await page.screenshot({ fullPage: true }),
          contentType: 'image/png',
        });
      });
    }
  }

  await sender.context.close();
  await recipient.context.close();
});
