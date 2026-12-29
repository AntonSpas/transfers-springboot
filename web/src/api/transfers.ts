import { queryOptions } from '@tanstack/react-query';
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

/** Ключ кэша всех списков переводов; инвалидируется после отправки и смены статуса. */
export const transfersQueryKey = ['transfers'] as const;

export type TransferDirectionFilter = 'all' | 'outgoing' | 'incoming';
export type TransferStatus = Transfer['status'];

export interface TransferListParams {
  direction: TransferDirectionFilter;
  status: TransferStatus | undefined;
  /** Только переводы за последние столько дней; без значения за всё время. */
  days: number | undefined;
  /** Номер страницы с нуля. */
  page: number;
  size: number;
}

const DAY_MS = 24 * 60 * 60 * 1000;

/** `GET /transfers`: свои переводы, новые сверху. */
export function transfersQueryOptions(params: TransferListParams) {
  const { direction, status, days, page, size } = params;
  return queryOptions({
    queryKey: [...transfersQueryKey, params] as const,
    queryFn: async ({ signal }) =>
      unwrap(
        await api.transfer.GET('/transfers', {
          params: {
            query: {
              direction,
              page,
              size,
              ...(status ? { status } : {}),
              // Начало периода считается в момент запроса, а не хранится в ключе кэша.
              ...(days ? { from: new Date(Date.now() - days * DAY_MS).toISOString() } : {}),
            },
          },
          signal,
        }),
      ),
  });
}

export type TransferListItem = NonNullable<
  Awaited<ReturnType<NonNullable<ReturnType<typeof transfersQueryOptions>['queryFn']>>>
>['content'][number];

/**
 * `POST /transfers/{id}/reversal`: вернуть свой выполненный перевод целиком, вместе с комиссией. 201 (возврат
 * проведён) и 200 (уже был возвращён) отдают один и тот же перевод, поэтому повтор безопасен.
 */
export async function requestReversal(id: string) {
  return unwrap(await api.transfer.POST('/transfers/{id}/reversal', { params: { path: { id } } }));
}
