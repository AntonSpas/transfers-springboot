import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// Прокси к бэкенду добавляется в задаче 2.4.
export default defineConfig({
  plugins: [react()],
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    css: { include: [/theme\/global\.css/] },
  },
});
