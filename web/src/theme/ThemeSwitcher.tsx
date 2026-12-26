import { SegmentedControl, useMantineColorScheme, type MantineColorScheme } from '@mantine/core';

const fullLabels: Record<MantineColorScheme, string> = {
  light: 'Светлая',
  dark: 'Тёмная',
  auto: 'Как в системе',
};

/** В узком боковом меню третья кнопка называется «Авто», как в макете. */
const compactLabels: Record<MantineColorScheme, string> = {
  light: 'Светлая',
  dark: 'Тёмная',
  auto: 'Авто',
};

const schemes: readonly MantineColorScheme[] = ['light', 'dark', 'auto'];

function isScheme(value: string): value is MantineColorScheme {
  return schemes.some((scheme) => scheme === value);
}

interface ThemeSwitcherProps {
  /** Короткие подписи и меньший размер для бокового меню. */
  compact?: boolean;
}

export function ThemeSwitcher({ compact = false }: ThemeSwitcherProps) {
  const { colorScheme, setColorScheme } = useMantineColorScheme();
  const labels = compact ? compactLabels : fullLabels;
  return (
    <SegmentedControl
      aria-label="Тема оформления"
      data={schemes.map((scheme) => ({ value: scheme, label: labels[scheme] }))}
      value={colorScheme}
      size={compact ? 'xs' : 'md'}
      onChange={(value) => {
        if (isScheme(value)) {
          setColorScheme(value);
        }
      }}
      fullWidth
    />
  );
}
