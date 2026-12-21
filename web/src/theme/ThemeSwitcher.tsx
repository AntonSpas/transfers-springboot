import { SegmentedControl, useMantineColorScheme, type MantineColorScheme } from '@mantine/core';

const options: { value: MantineColorScheme; label: string }[] = [
  { value: 'light', label: 'Светлая' },
  { value: 'dark', label: 'Тёмная' },
  { value: 'auto', label: 'Как в системе' },
];

function isScheme(value: string): value is MantineColorScheme {
  return options.some((option) => option.value === value);
}

export function ThemeSwitcher() {
  const { colorScheme, setColorScheme } = useMantineColorScheme();
  return (
    <SegmentedControl
      aria-label="Тема оформления"
      data={options}
      value={colorScheme}
      onChange={(value) => {
        if (isScheme(value)) {
          setColorScheme(value);
        }
      }}
      fullWidth
    />
  );
}
