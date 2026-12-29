import '@testing-library/jest-dom/vitest';
import { cleanup } from '@testing-library/react';
import { afterEach, beforeEach, vi } from 'vitest';

// jsdom не реализует matchMedia и ResizeObserver, а Mantine их использует.
// Тесты управляют «системной» темой и шириной окна через mockMatchMedia (см. matchMedia.ts).
class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}
vi.stubGlobal('ResizeObserver', ResizeObserverStub);

beforeEach(() => {
  // Тесты настроек сборки (vite/) идут в окружении node, где окна нет.
  if (typeof window === 'undefined') {
    return;
  }
  window.localStorage.clear();
  document.documentElement.removeAttribute('data-mantine-color-scheme');
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.stubGlobal('ResizeObserver', ResizeObserverStub);
});
