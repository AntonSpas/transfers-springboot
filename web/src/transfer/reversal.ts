/** Срок для переводов без `reversibleUntil` (проведены до того, как сервер начал его отдавать). */
const FALLBACK_WINDOW_MS = 24 * 60 * 60 * 1000;

interface Reversible {
  status: string;
  updatedAt: string;
  reversibleUntil?: string | null;
}

/**
 * Показывать ли кнопку возврата. Срок присылает сервер (`reversibleUntil`), окончательное решение тоже за ним:
 * кнопка только не предлагает то, в чём заведомо откажут.
 */
export function isReversalOffered(transfer: Reversible, now = Date.now()): boolean {
  if (transfer.status !== 'COMPLETED') {
    return false;
  }
  const until =
    transfer.reversibleUntil == null
      ? Date.parse(transfer.updatedAt) + FALLBACK_WINDOW_MS
      : Date.parse(transfer.reversibleUntil);
  return now < until;
}
