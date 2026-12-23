import { QueryClient } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { StrictMode } from 'react';
import { describe, expect, it } from 'vitest';
import { QueryProvider } from '../api/QueryProvider';
import { createTokenStore } from '../api/tokenStore';
import { ThemeProvider } from '../theme/ThemeProvider';
import { apiErrorResponse, createMockFetch, jsonText } from '../test/mockFetch';
import { SessionProvider } from './SessionProvider';
import { createSessionService } from './sessionService';
import { useSession } from './useSession';

function Probe() {
  const { status, signOut } = useSession();
  return (
    <div>
      <p>статус: {status}</p>
      <button type="button" onClick={() => void signOut()}>
        выйти
      </button>
    </div>
  );
}

function setup(respond: Parameters<typeof createMockFetch>[0]) {
  const mock = createMockFetch(respond);
  const service = createSessionService({
    tokenStore: createTokenStore(),
    baseUrl: 'http://localhost',
    fetchImpl: mock.fetchImpl,
  });
  const client = new QueryClient();
  render(
    <StrictMode>
      <ThemeProvider env="test">
        <QueryProvider client={client}>
          <SessionProvider service={service}>
            <Probe />
          </SessionProvider>
        </QueryProvider>
      </ThemeProvider>
    </StrictMode>,
  );
  return { service, client, requests: mock.requests };
}

describe('SessionProvider', () => {
  it('пока идёт refresh, показывает загрузку, а не содержимое; затем содержимое', async () => {
    let finish: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      finish = resolve;
    });
    setup(async () => {
      await gate;
      return jsonText('{"accessToken":"t"}');
    });
    expect(screen.getByRole('status', { name: 'Загрузка' })).toBeInTheDocument();
    expect(screen.queryByText(/статус:/)).not.toBeInTheDocument();
    finish();
    expect(await screen.findByText('статус: authenticated')).toBeInTheDocument();
    expect(screen.queryByRole('status', { name: 'Загрузка' })).not.toBeInTheDocument();
  });

  it('в StrictMode при старте уходит ровно один refresh', async () => {
    const { requests } = setup(() => jsonText('{"accessToken":"t"}'));
    await screen.findByText('статус: authenticated');
    expect(requests).toHaveLength(1);
  });

  it('без сессии (401) показывает содержимое со статусом anonymous', async () => {
    setup(() => apiErrorResponse(401, 'INVALID_REFRESH_TOKEN'));
    expect(await screen.findByText('статус: anonymous')).toBeInTheDocument();
  });

  it('выход очищает кэш запросов', async () => {
    const user = userEvent.setup();
    const { client } = setup((r) =>
      r.url.endsWith('/auth/logout')
        ? new Response(null, { status: 204 })
        : jsonText('{"accessToken":"t"}'),
    );
    await screen.findByText('статус: authenticated');
    client.setQueryData(['accounts'], [{ id: 'a1' }]);
    await user.click(screen.getByRole('button', { name: 'выйти' }));
    await waitFor(() => {
      expect(client.getQueryData(['accounts'])).toBeUndefined();
    });
    expect(screen.getByText('статус: anonymous')).toBeInTheDocument();
  });
});
