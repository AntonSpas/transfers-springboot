import '@fontsource-variable/inter/wght.css';
import '@fontsource-variable/space-grotesk/wght.css';
import '@mantine/core/styles.css';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { session } from './api/instance';
import { QueryProvider } from './api/QueryProvider';
import { App } from './App';
import { SessionProvider } from './auth/SessionProvider';
import { UpdatePrompt } from './pwa/UpdatePrompt';
import './theme/global.css';
import { ThemeProvider } from './theme/ThemeProvider';

const container = document.getElementById('root');
if (!container) {
  throw new Error('Не найден элемент #root');
}

createRoot(container).render(
  <StrictMode>
    <ThemeProvider>
      <UpdatePrompt />
      <QueryProvider>
        <SessionProvider service={session}>
          <App />
        </SessionProvider>
      </QueryProvider>
    </ThemeProvider>
  </StrictMode>,
);
