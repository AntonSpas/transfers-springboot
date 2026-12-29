import { useMediaQuery } from '@mantine/hooks';
import { DESKTOP_QUERY } from './breakpoints';

/**
 * Десктопная раскладка (боковое меню) или мобильная (нижняя панель).
 * Значение читается сразу при первой отрисовке, а не после неё: иначе на широком экране
 * на мгновение мелькала бы нижняя панель.
 */
export function useIsDesktop(): boolean {
  return useMediaQuery(DESKTOP_QUERY, false, { getInitialValueInEffect: false });
}
