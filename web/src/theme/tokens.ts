import type { MantineColorsTuple } from '@mantine/core';

/**
 * Токены дизайна из docs/design/README.md. Единственное место, где живут значения цветов.
 * Компоненты берут их через CSS-переменные `--app-*` (см. theme.ts) или через палитру Mantine.
 */

/** Акцент: индекс 4 это кнопка #3DDC97 в обеих темах, индекс 7 это текст акцента в светлой теме. */
export const mint: MantineColorsTuple = [
  '#E3F7EE',
  '#C7EFDD',
  '#A9E3C8',
  '#7BE8B5',
  '#3DDC97',
  '#2FC283',
  '#1FA56C',
  '#0B7A4F',
  '#0B6A44',
  '#14352A',
];

/**
 * Палитра `dark` Mantine привязана к токенам тёмной темы:
 * 0 текст, 1 подписи полей, 2 второй текст, 3 заглушка поля, 4 рамка поля,
 * 5 рамка и наведение, 6 поверхность, 7 фон страницы, 8 боковое меню, 9 самый тёмный.
 */
export const dark: MantineColorsTuple = [
  '#E8EEF5',
  '#C5D0DC',
  '#9AA8B8',
  '#8493A5',
  '#3A4A5E',
  '#263140',
  '#151B23',
  '#0B0F14',
  '#10161D',
  '#070A0E',
];

/** Палитра `gray` под светлую тему: 0 фон страницы, 2 рамка, 4 рамка поля, 6 второй текст, 7 подписи. */
export const gray: MantineColorsTuple = [
  '#F3F6F8',
  '#EAEFF3',
  '#DDE3EA',
  '#B9C3CE',
  '#7A8999',
  '#66737F',
  '#52606F',
  '#3D4A58',
  '#2A3541',
  '#0E1620',
];

/** Текст на мятной кнопке (одинаков в обеих темах). Mantine берёт его как `theme.black` при autoContrast. */
export const onAccent = '#04140C';

type SchemeTokens = Readonly<Record<string, string>>;

export const lightTokens: SchemeTokens = {
  '--app-bg': '#F3F6F8',
  '--app-surface': '#FFFFFF',
  '--app-nav': '#FFFFFF',
  '--app-border': '#DDE3EA',
  '--app-border-input': '#7A8999',
  '--app-text': '#0E1620',
  '--app-text-secondary': '#52606F',
  '--app-label': '#3D4A58',
  '--app-accent': '#3DDC97',
  '--app-accent-text': '#0B7A4F',
  '--app-active-bg': '#E3F7EE',
  '--app-card-gradient': 'linear-gradient(135deg, #D6F4E6, #FFFFFF)',
  '--app-card-border': '#A9E3C8',
  '--app-amount-in': '#0B7A4F',
  '--app-error-bg': '#FDECEE',
  '--app-error-border': '#F2B8BE',
  '--app-error-text': '#A1202C',
  '--app-status-completed-bg': '#DDF6EA',
  '--app-status-completed-fg': '#0B6A44',
  '--app-status-pending-bg': '#FFF0CC',
  '--app-status-pending-fg': '#7A4B00',
  '--app-status-reversed-bg': '#E8EDF2',
  '--app-status-reversed-fg': '#3D4A58',
  '--app-status-failed-bg': '#FDE3E6',
  '--app-status-failed-fg': '#A1202C',
};

export const darkTokens: SchemeTokens = {
  '--app-bg': '#0B0F14',
  '--app-surface': '#151B23',
  '--app-nav': '#10161D',
  '--app-border': '#263140',
  '--app-border-input': '#3A4A5E',
  '--app-text': '#E8EEF5',
  '--app-text-secondary': '#9AA8B8',
  '--app-label': '#C5D0DC',
  '--app-accent': '#3DDC97',
  '--app-accent-text': '#3DDC97',
  '--app-active-bg': '#1B2A26',
  '--app-card-gradient': 'linear-gradient(135deg, #1B3A2E, #151B23)',
  '--app-card-border': '#2B5444',
  '--app-amount-in': '#3DDC97',
  '--app-error-bg': '#2A1417',
  '--app-error-border': '#5A2A30',
  '--app-error-text': '#FF9AA2',
  '--app-status-completed-bg': '#14352A',
  '--app-status-completed-fg': '#3DDC97',
  '--app-status-pending-bg': '#3A2F12',
  '--app-status-pending-fg': '#F2C46D',
  '--app-status-reversed-bg': '#222B37',
  '--app-status-reversed-fg': '#B6C2CF',
  '--app-status-failed-bg': '#3A1A1E',
  '--app-status-failed-fg': '#FF9AA2',
};
