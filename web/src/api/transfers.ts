import { unwrap } from './client';
import { api } from './instance';

/**
 * `POST /transfers`. Ключ идемпотентности обязателен: по нему сервер отличает повтор той же попытки от нового
 * перевода. 201 (создан), 200 (повтор) и 202 (принят, ещё не проведён) возвращают один и тот же объект:
 * исход виден по `status`. Отказ по делу (например, нет денег) это не ошибка HTTP, а статус FAILED.
 */
export async function requestTransfer(params: {
  fromAccountId: string;
  toAccountId: string;
  amount: string;
  currency: string;
  idempotencyKey: string;
}) {
  const { idempotencyKey, ...body } = params;
  return unwrap(
    await api.transfer.POST('/transfers', {
      params: { header: { 'Idempotency-Key': idempotencyKey } },
      body,
    }),
  );
}

/** Ключ кэша одного перевода. */
export const transferQueryKey = (id: string) => ['transfer', id] as const;

/** `GET /transfers/{id}`: текущее состояние своего перевода. */
export async function requestTransferById(id: string, signal?: AbortSignal) {
  return unwrap(
    await api.transfer.GET('/transfers/{id}', {
      params: { path: { id } },
      ...(signal ? { signal } : {}),
    }),
  );
}

export type Transfer = Awaited<ReturnType<typeof requestTransferById>>;
