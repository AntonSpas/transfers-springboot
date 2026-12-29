import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithTheme } from '../test/renderWithTheme';
import { UpdatePrompt } from './UpdatePrompt';

// Виртуальный модуль плагина заменён: в тестах service worker нет.
const sw = vi.hoisted(() => ({ waiting: false, update: vi.fn(() => Promise.resolve()) }));

vi.mock('virtual:pwa-register/react', () => ({
  useRegisterSW: () => ({
    needRefresh: useState(sw.waiting),
    updateServiceWorker: sw.update,
  }),
}));

describe('предложение обновиться', () => {
  beforeEach(() => {
    sw.waiting = false;
    sw.update.mockClear();
  });

  it('не показывается, пока новой версии нет', () => {
    renderWithTheme(<UpdatePrompt />);
    expect(screen.queryByText('Доступна новая версия')).not.toBeInTheDocument();
  });

  it('«Обновить» включает новую версию', async () => {
    sw.waiting = true;
    renderWithTheme(<UpdatePrompt />);
    await userEvent.click(screen.getByRole('button', { name: 'Обновить' }));
    expect(sw.update).toHaveBeenCalledWith(true);
  });

  it('«Позже» закрывает предложение и ничего не перезагружает', async () => {
    sw.waiting = true;
    renderWithTheme(<UpdatePrompt />);
    await userEvent.click(screen.getByRole('button', { name: 'Позже' }));
    expect(screen.queryByText('Доступна новая версия')).not.toBeInTheDocument();
    expect(sw.update).not.toHaveBeenCalled();
  });
});
