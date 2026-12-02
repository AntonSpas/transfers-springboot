// Операции нагрузки. Длительности и исходы считаются только здесь, поэтому подготовка в них не попадает.
import http from 'k6/http';
import { check } from 'k6';
import { Counter, Trend } from 'k6/metrics';
import { params } from './params.js';

const transferDuration = new Trend('transfer_duration', true);
const balanceDuration = new Trend('balance_duration', true);
const historyDuration = new Trend('history_duration', true);
const completed = new Counter('transfers_completed');
const pending = new Counter('transfers_pending');
const failed = new Counter('transfers_failed');

const HISTORY_PAGE_SIZE = 20;

export function randomIndex(from, to) {
  return from + Math.floor(Math.random() * (to - from));
}

// Случайный пользователь, кроме указанного.
export function otherUser(users, excluded) {
  const index = randomIndex(0, users.length - 1);
  return users[index >= excluded ? index + 1 : index];
}

function json(response) {
  try {
    return response.json();
  } catch (e) {
    return null;
  }
}

// Новый Idempotency-Key на каждую операцию: повторы здесь не проверяются.
export function transfer(sender, recipient) {
  const response = http.post(`${params.transferUrl}/transfers`,
    JSON.stringify({ fromAccountId: sender.accountId, toAccountId: recipient.accountId, amount: 1, currency: 'RUB' }),
    {
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${sender.token}`,
        'Idempotency-Key': crypto.randomUUID(),
      },
      tags: { name: 'POST /transfers' },
    });
  transferDuration.add(response.timings.duration);

  const body = json(response);
  const status = body ? body.status : null;
  // 201: перевод завершён (COMPLETED или отклонён: FAILED); 202: исход пока неизвестен (PENDING)
  const accepted = check(response, {
    'перевод: 201 COMPLETED или FAILED либо 202 PENDING': (r) =>
      (r.status === 201 && (status === 'COMPLETED' || status === 'FAILED'))
      || (r.status === 202 && status === 'PENDING'),
  });
  if (accepted) {
    (status === 'COMPLETED' ? completed : status === 'PENDING' ? pending : failed).add(1);
  }
}

export function balance(user) {
  const response = http.get(`${params.accountUrl}/accounts/${user.accountId}/balance`, {
    headers: { Authorization: `Bearer ${user.token}` },
    tags: { name: 'GET /accounts/{id}/balance' },
  });
  balanceDuration.add(response.timings.duration);
  check(response, {
    'баланс: 200 и свой счёт': (r) => {
      const body = json(r);
      return r.status === 200 && body !== null && body.accountId === user.accountId;
    },
  });
}

export function history(user) {
  const response = http.get(
    `${params.accountUrl}/accounts/${user.accountId}/transactions?page=0&size=${HISTORY_PAGE_SIZE}`, {
      headers: { Authorization: `Bearer ${user.token}` },
      tags: { name: 'GET /accounts/{accountId}/transactions' },
    });
  historyDuration.add(response.timings.duration);
  check(response, {
    'история: 200 и непустая страница': (r) => {
      const body = json(r);
      return r.status === 200 && body !== null && Array.isArray(body.content) && body.content.length > 0;
    },
  });
}
