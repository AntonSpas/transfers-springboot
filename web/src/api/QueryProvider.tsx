import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { useState, type ReactNode } from 'react';
import { createQueryClient } from './queryClient';

interface QueryProviderProps {
  children: ReactNode;
  /** Свой клиент (тесты); по умолчанию создаётся один на всё приложение. */
  client?: QueryClient;
}

export function QueryProvider({ children, client }: QueryProviderProps) {
  const [ownClient] = useState(createQueryClient);
  return <QueryClientProvider client={client ?? ownClient}>{children}</QueryClientProvider>;
}
