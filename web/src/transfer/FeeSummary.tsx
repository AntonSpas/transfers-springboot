import { formatMoney, isPositiveAmount } from '../lib/money';
import classes from './FeeSummary.module.css';
import type { FeeState } from './useTransferFee';

/** Строка под суммой: «Комиссия» и «Спишется». */
export function FeeSummary({ state, currency }: { state: FeeState; currency: string }) {
  let content = null;
  if (state.kind === 'loading') {
    content = <span>Считаем комиссию…</span>;
  } else if (state.kind === 'ready') {
    content = (
      <>
        <span>
          {isPositiveAmount(state.fee)
            ? `Комиссия ${formatMoney(state.fee, currency)}`
            : 'Без комиссии'}
        </span>
        <span>Спишется {formatMoney(state.total, currency)}</span>
      </>
    );
  } else if (state.kind === 'unavailable') {
    content = <span>Не удалось рассчитать комиссию. Она будет посчитана при отправке.</span>;
  }
  return (
    <div role="status" aria-label="Расчёт комиссии" className={classes.summary}>
      {content}
    </div>
  );
}
