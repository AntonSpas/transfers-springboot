import { unwrap } from './client';
import { api } from './instance';

/**
 * `GET /accounts/{id}/transfer-fee`: сколько будет стоить перевод этой суммы с этого счёта. Комиссию считает
 * только сервер; это расчёт до отправки, окончательную определяет сам перевод.
 */
export async function requestTransferFee(accountId: string, amount: string, signal?: AbortSignal) {
  return unwrap(
    await api.account.GET('/accounts/{id}/transfer-fee', {
      params: { path: { id: accountId }, query: { amount } },
      ...(signal ? { signal } : {}),
    }),
  );
}
