import { useDebouncedValue } from '@mantine/hooks';
import { useQuery } from '@tanstack/react-query';
import { requestTransferFee } from '../api/fee';
import { isAmountString } from '../lib/money';

/** Пауза после набора, чтобы расчёт не уходил на каждую цифру. */
export const FEE_DEBOUNCE_MS = 400;

export type FeeState =
  | { kind: 'idle' }
  | { kind: 'loading' }
  | { kind: 'ready'; fee: string; total: string }
  | { kind: 'unavailable' };

/**
 * Комиссия для введённой суммы. Показывается только расчёт ровно для текущих счёта и суммы: пока идёт пауза
 * или запрос, прежние цифры на экран не попадают.
 */
export function useTransferFee(
  accountId: string | undefined,
  amount: string | undefined,
): FeeState {
  const [debounced] = useDebouncedValue(amount, FEE_DEBOUNCE_MS);
  const ready = accountId !== undefined && amount !== undefined && debounced === amount;

  const preview = useQuery({
    queryKey: ['transfer-fee', accountId, debounced],
    queryFn: ({ signal }) => requestTransferFee(accountId ?? '', debounced ?? '', signal),
    enabled: ready,
    retry: false,
    // Ставку меняют редко, но всегда старый расчёт не показываем.
    staleTime: 60_000,
  });

  if (amount === undefined || accountId === undefined) {
    return { kind: 'idle' };
  }
  if (ready && preview.data !== undefined) {
    const { fee, total } = preview.data;
    // Ответ не того вида не должен ронять форму: форматирование принимает только строки сумм.
    return isAmountString(fee) && isAmountString(total)
      ? { kind: 'ready', fee, total }
      : { kind: 'unavailable' };
  }
  return ready && preview.isError ? { kind: 'unavailable' } : { kind: 'loading' };
}
