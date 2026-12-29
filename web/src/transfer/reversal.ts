/**
 * Сколько после перевода показывать кнопку возврата. Повторяет `app.reversal.window` account-service по
 * умолчанию (24 часа): API эту настройку не отдаёт. Окончательное решение принимает сервер.
 */
export const REVERSAL_WINDOW_MS = 24 * 60 * 60 * 1000;

/**
 * Отсчёт от `updatedAt`, то есть от момента проведения: перевод, долго висевший в обработке, нельзя
 * считать по времени создания.
 */
export function isReversalOffered(
  transfer: { status: string; updatedAt: string },
  now = Date.now(),
): boolean {
  return (
    transfer.status === 'COMPLETED' && now - Date.parse(transfer.updatedAt) < REVERSAL_WINDOW_MS
  );
}
