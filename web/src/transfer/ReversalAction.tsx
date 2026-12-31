import { Button, Modal } from '@mantine/core';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { accountsQueryKey } from '../api/accounts';
import { transactionsQueryKey } from '../api/transactions';
import {
  requestReversal,
  transferQueryKey,
  transfersQueryKey,
  type Transfer,
} from '../api/transfers';
import { formatDay, formatTime } from '../lib/dates';
import { describeReversalFailure } from './transferErrors';
import { isReversalOffered } from './reversal';
import classes from './ReversalAction.module.css';

/** Кнопка «Вернуть перевод» с подтверждением. Показывает и ошибку, даже когда кнопки уже нет. */
export function ReversalAction({ transfer }: { transfer: Transfer }) {
  const [asking, setAsking] = useState(false);
  const inFlight = useRef(false);
  const queryClient = useQueryClient();
  const { id, fromAccountId, toAccountId } = transfer;

  const reversal = useMutation({
    mutationFn: () => requestReversal(id),
    onSuccess: (reversed) => {
      queryClient.setQueryData(transferQueryKey(id), reversed);
    },
    // И после ошибки: при обрыве связи деньги могли уже вернуться, а 409 значит, что данные устарели.
    onSettled: () => {
      inFlight.current = false;
      setAsking(false);
      for (const queryKey of [
        transferQueryKey(id),
        transfersQueryKey,
        accountsQueryKey,
        transactionsQueryKey(fromAccountId),
        transactionsQueryKey(toAccountId),
      ]) {
        void queryClient.invalidateQueries({ queryKey });
      }
    },
  });

  function confirm() {
    if (inFlight.current) {
      return;
    }
    inFlight.current = true;
    reversal.mutate();
  }

  const offered = isReversalOffered(transfer);
  const until = transfer.reversibleUntil;
  const deadline =
    until == null
      ? 'Возврат доступен ограниченное время после перевода.'
      : `Вернуть можно до: ${formatDay(until)}, ${formatTime(until)}.`;
  return (
    <>
      {reversal.isError && transfer.status !== 'REVERSED' ? (
        <div role="alert" className={classes.banner}>
          {describeReversalFailure(reversal.error)}
        </div>
      ) : null}
      {offered ? (
        <>
          <Button
            variant="default"
            size="lg"
            onClick={() => {
              reversal.reset();
              setAsking(true);
            }}
          >
            Вернуть перевод
          </Button>
          <p className={classes.hint}>Деньги вместе с комиссией вернутся на ваш счёт. {deadline}</p>
        </>
      ) : null}
      <Modal
        opened={asking}
        onClose={() => {
          if (!reversal.isPending) {
            setAsking(false);
          }
        }}
        title="Вернуть перевод?"
        centered
        radius="lg"
        withCloseButton={false}
        // Шапка и тело окна одного цвета.
        styles={{
          content: { backgroundColor: 'var(--app-surface)' },
          header: { backgroundColor: 'var(--app-surface)' },
        }}
      >
        <p className={classes.question}>
          Деньги вернутся на ваш счёт, получатель их лишится. Отменить возврат нельзя.
        </p>
        <div className={classes.buttons}>
          <Button
            variant="default"
            disabled={reversal.isPending}
            onClick={() => {
              setAsking(false);
            }}
          >
            Отмена
          </Button>
          <Button loading={reversal.isPending} onClick={confirm}>
            Да, вернуть
          </Button>
        </div>
      </Modal>
    </>
  );
}
