import { Button } from '@mantine/core';
import { describeApiError, formatWait } from '../api/errorMessages';
import { currencyNameLower } from '../lib/currencies';
import classes from './RecipientStatus.module.css';
import type { RecipientState } from './useRecipientLookup';

interface RecipientStatusProps {
  state: RecipientState;
  currency: string;
  /** Найден тот же счёт, с которого списываем (своя почта). */
  isSourceAccount: boolean;
}

/** Строка под полем почты: ищем, найден, не найден, лимит, ошибка. */
export function RecipientStatus({ state, currency, isSourceAccount }: RecipientStatusProps) {
  let content = null;
  if (state.kind === 'searching') {
    content = <span className={classes.muted}>Ищем счёт…</span>;
  } else if (state.kind === 'found') {
    content = isSourceAccount ? (
      <span className={classes.bad}>
        Это ваш счёт списания. Укажите другую почту или другой счёт.
      </span>
    ) : (
      <span className={classes.good}>
        Счёт найден · {state.name === undefined ? null : `${state.name} · `}
        {currencyNameLower(currency)}
      </span>
    );
  } else if (state.kind === 'not-found') {
    content = (
      <span className={classes.bad}>Получатель не найден. Проверьте почту и валюту счёта.</span>
    );
  } else if (state.kind === 'rate-limited') {
    content = (
      <span className={classes.bad}>
        Слишком много поисков. Повторите через {formatWait(state.secondsLeft)}.
      </span>
    );
  } else if (state.kind === 'error') {
    content = (
      <span className={classes.bad}>
        {describeApiError(state.error)}{' '}
        <Button variant="subtle" size="compact-sm" onClick={state.retry}>
          Повторить
        </Button>
      </span>
    );
  }
  // Область живёт всегда: программы чтения с экрана объявляют только изменения в уже существующей.
  return (
    <div role="status" aria-label="Поиск получателя" className={classes.status}>
      {content}
    </div>
  );
}
