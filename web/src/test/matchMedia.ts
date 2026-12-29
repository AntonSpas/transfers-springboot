import { vi } from 'vitest';

/** Устаревшие addListener и removeListener не нужны: Mantine подписывается через addEventListener. */
type MockMediaQueryList = Pick<
  MediaQueryList,
  'matches' | 'media' | 'onchange' | 'addEventListener' | 'removeEventListener' | 'dispatchEvent'
>;

export interface MediaState {
  /** Ширина окна в CSS-пикселях для запросов min-width и max-width. */
  width?: number;
  /** Системная тёмная тема (prefers-color-scheme: dark). */
  prefersDark?: boolean;
}

function matches(query: string, state: MediaState): boolean {
  const width = state.width ?? 1280;
  const min = /\(min-width:\s*([\d.]+)(px|em)\)/.exec(query);
  const max = /\(max-width:\s*([\d.]+)(px|em)\)/.exec(query);
  const toPx = (value: string, unit: string) => Number(value) * (unit === 'em' ? 16 : 1);
  if (query.includes('prefers-color-scheme: dark')) {
    return state.prefersDark ?? false;
  }
  if (query.includes('prefers-reduced-motion')) {
    return false;
  }
  if (min?.[1] !== undefined && min[2] !== undefined && width < toPx(min[1], min[2])) {
    return false;
  }
  if (max?.[1] !== undefined && max[2] !== undefined && width > toPx(max[1], max[2])) {
    return false;
  }
  return true;
}

/** Подменяет window.matchMedia: ширина окна и системная тема задаются в тесте. */
export function mockMatchMedia(state: MediaState = {}): void {
  vi.stubGlobal('matchMedia', (query: string): MockMediaQueryList => ({
    matches: matches(query, state),
    media: query,
    onchange: null,
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
    dispatchEvent: () => false,
  }));
}
