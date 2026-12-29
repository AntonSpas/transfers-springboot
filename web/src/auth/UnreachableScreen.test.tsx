import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { createTokenStore } from '../api/tokenStore';
import { apiErrorResponse, jsonText } from '../test/mockFetch';
import { renderApp } from '../test/renderApp';
import { createSessionService } from './sessionService';

/** Приложение, у которого проверка сессии при старте не удаётся, пока `online` равно false. */
function renderOffline(path: string, answer: () => Response) {
  const network = { online: false, refreshes: 0 };
  const service = createSessionService({
    tokenStore: createTokenStore(),
    baseUrl: 'http://localhost',
    fetchImpl: () => {
      network.refreshes += 1;
      return network.online
        ? Promise.resolve(answer())
        : Promise.reject(new TypeError('Failed to fetch'));
    },
  });
  renderApp(path, { service, authenticated: false });
  return network;
}

const signedIn = () => jsonText('{"accessToken":"tok"}');
const noCookie = () => apiErrorResponse(401, 'INVALID_REFRESH_TOKEN');
const offlineTitle = { name: 'Нет связи с сервером' };

describe('экран «нет связи»', () => {
  it('вместо формы входа; кнопка «Повторить» возвращает на ту же страницу', async () => {
    const user = userEvent.setup();
    const network = renderOffline('/more', signedIn);
    expect(await screen.findByRole('heading', offlineTitle)).toBeInTheDocument();
    expect(screen.queryByLabelText('Пароль')).not.toBeInTheDocument();

    network.online = true;
    await user.click(screen.getByRole('button', { name: 'Повторить' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Ещё' })).toBeInTheDocument();
  });

  it('повторяет проверку сам, когда браузер сообщает, что сеть вернулась', async () => {
    const network = renderOffline('/more', noCookie);
    await screen.findByRole('heading', offlineTitle);

    network.online = true;
    window.dispatchEvent(new Event('online'));
    // cookie нет: после восстановления связи это обычный экран входа
    expect(await screen.findByLabelText('Пароль')).toBeInTheDocument();
    expect(network.refreshes).toBe(2);
  });

  it('остаётся на экране, если связи всё ещё нет', async () => {
    const user = userEvent.setup();
    const network = renderOffline('/', signedIn);
    await screen.findByRole('heading', offlineTitle);
    await user.click(screen.getByRole('button', { name: 'Повторить' }));
    await waitFor(() => {
      expect(network.refreshes).toBe(2);
    });
    expect(screen.getByRole('heading', offlineTitle)).toBeInTheDocument();
  });
});
