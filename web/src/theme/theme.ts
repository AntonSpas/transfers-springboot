import {
  Button,
  createTheme,
  InputWrapper,
  Menu,
  NumberInput,
  Paper,
  SegmentedControl,
  PasswordInput,
  Select,
  TextInput,
  type CSSVariablesResolver,
} from '@mantine/core';
import { dark, darkTokens, gray, lightTokens, mint, onAccent } from './tokens';

const bodyFont = "'Inter Variable', system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif";
const headingFont =
  "'Space Grotesk Variable', 'Inter Variable', system-ui, -apple-system, 'Segoe UI', sans-serif";

export const theme = createTheme({
  primaryColor: 'mint',
  // Один и тот же оттенок кнопки (#3DDC97) в обеих темах.
  primaryShade: { light: 4, dark: 4 },
  colors: { mint, dark, gray },
  // Текст на заливке выбирается автоматически по яркости фона; «чёрный» темы это #04140C из макета.
  autoContrast: true,
  black: onAccent,
  fontFamily: bodyFont,
  fontFamilyMonospace: 'ui-monospace, SFMono-Regular, Menlo, Consolas, monospace',
  headings: {
    fontFamily: headingFont,
    fontWeight: '700',
    sizes: {
      h1: { fontSize: '2rem', lineHeight: '1.2' },
      h2: { fontSize: '1.5rem', lineHeight: '1.25' },
      h3: { fontSize: '1.25rem', lineHeight: '1.3' },
    },
  },
  fontSizes: { xs: '0.8125rem', sm: '0.875rem', md: '0.9375rem', lg: '1rem', xl: '1.125rem' },
  // Радиусы: поля 12–14, карточки 16–20, кнопки 12–16.
  radius: { xs: '0.5rem', sm: '0.75rem', md: '0.875rem', lg: '1.25rem', xl: '1.5rem' },
  defaultRadius: 'md',
  // Тени в дизайне не используются.
  shadows: { xs: 'none', sm: 'none', md: 'none', lg: 'none', xl: 'none' },
  focusRing: 'auto',
  respectReducedMotion: true,
  components: {
    // Карточки лежат на «поверхности», а не на цвете страницы (по умолчанию Mantine берёт цвет страницы).
    Paper: Paper.extend({
      defaultProps: { radius: 'lg' },
      styles: { root: { backgroundColor: 'var(--app-surface)', borderColor: 'var(--app-border)' } },
    }),
    // Выпадающее меню лежит на поверхности и имеет рамку из токенов.
    Menu: Menu.extend({
      styles: {
        dropdown: { backgroundColor: 'var(--app-surface)', borderColor: 'var(--app-border)' },
      },
    }),
    // Подписи полей мельче и спокойнее текста (токен «подписи полей»).
    InputWrapper: InputWrapper.extend({
      styles: {
        label: {
          color: 'var(--app-label)',
          fontSize: 'var(--mantine-font-size-xs)',
          fontWeight: 500,
          marginBottom: '0.375rem',
        },
      },
    }),
    // Переключатель: рамка и поверхность из токенов, активный сегмент мятный, как в макете профиля.
    SegmentedControl: SegmentedControl.extend({
      // Разделителей между сегментами в макете нет.
      defaultProps: { withItemsBorders: false },
      vars: () => ({
        root: {
          '--sc-color': 'var(--app-active-bg)',
          '--sc-label-color': 'var(--app-accent-text)',
        },
      }),
      styles: {
        root: { backgroundColor: 'var(--app-surface)', border: '1px solid var(--app-border)' },
        indicator: { boxShadow: 'none' },
      },
    }),
    // Размер lg это высота 50 px: поля 48–52, кнопки 40–56, область нажатия не меньше 44.
    Button: Button.extend({ defaultProps: { size: 'lg', fw: 600 } }),
    TextInput: TextInput.extend({ defaultProps: { size: 'lg' } }),
    PasswordInput: PasswordInput.extend({ defaultProps: { size: 'lg' } }),
    NumberInput: NumberInput.extend({ defaultProps: { size: 'lg' } }),
    Select: Select.extend({ defaultProps: { size: 'lg' } }),
  },
});

/** Переменные Mantine и `--app-*` для обеих тем; значения собраны в tokens.ts. */
export const cssVariablesResolver: CSSVariablesResolver = () => ({
  variables: {},
  light: {
    '--mantine-color-body': lightTokens['--app-bg'] ?? '',
    '--mantine-color-text': lightTokens['--app-text'] ?? '',
    '--mantine-color-dimmed': lightTokens['--app-text-secondary'] ?? '',
    '--mantine-color-default': lightTokens['--app-surface'] ?? '',
    '--mantine-color-default-border': lightTokens['--app-border'] ?? '',
    '--mantine-color-anchor': lightTokens['--app-accent-text'] ?? '',
    '--mantine-color-error': lightTokens['--app-error-text'] ?? '',
    '--mantine-color-placeholder': '#66737F',
    ...lightTokens,
  },
  dark: {
    '--mantine-color-body': darkTokens['--app-bg'] ?? '',
    '--mantine-color-text': darkTokens['--app-text'] ?? '',
    '--mantine-color-dimmed': darkTokens['--app-text-secondary'] ?? '',
    '--mantine-color-default': darkTokens['--app-surface'] ?? '',
    '--mantine-color-default-border': darkTokens['--app-border'] ?? '',
    '--mantine-color-anchor': darkTokens['--app-accent-text'] ?? '',
    '--mantine-color-error': darkTokens['--app-error-text'] ?? '',
    '--mantine-color-placeholder': '#8493A5',
    ...darkTokens,
  },
});
