// Подготовка данных в setup(): пользователи, по одному счёту в RUB и пополнения.
import http from 'k6/http';
import { check, fail } from 'k6';
import { GRACEFUL_STOP_SECONDS } from './common.js';
import { params } from './params.js';

const PASSWORD = 'load-test-password';
// запас до истечения токена на расхождение часов и медленные ответы
const TOKEN_MARGIN_SECONDS = 30;
const FIRST_DEPOSIT = 1000000;

function request(method, url, body, name, token, idempotencyKey) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  if (idempotencyKey) {
    headers['Idempotency-Key'] = idempotencyKey;
  }
  return { method, url, body: body ? JSON.stringify(body) : null, params: { headers, tags: { name } } };
}

// Отправляет запросы партией; любой неожиданный ответ прерывает тест с понятной причиной.
function sendAll(requests, expectedStatus, what) {
  return http.batch(requests).map((response) => {
    const ok = check(response, { [`подготовка: ${what}`]: (r) => r.status === expectedStatus });
    if (!ok) {
      fail(`подготовка, ${what}: ожидался ${expectedStatus}, получен ${response.status} `
        + `${response.error || response.body}`);
    }
    return response.json();
  });
}

function chunks(list, size) {
  const result = [];
  for (let i = 0; i < list.length; i += size) {
    result.push(list.slice(i, i + size));
  }
  return result;
}

function requireHealthy(baseUrl) {
  const response = http.get(`${baseUrl}/actuator/health`, { tags: { name: 'GET /actuator/health' } });
  if (response.status !== 200) {
    fail(`${baseUrl} не готов (статус ${response.status} ${response.error}). `
      + 'Сначала запустите сервисы: docker compose --profile apps up -d --build');
  }
}

function requireTokenOutlivesRun(startedMillis, ttlSeconds) {
  const needed = (Date.now() - startedMillis) / 1000 + params.durationSeconds
    + GRACEFUL_STOP_SECONDS + TOKEN_MARGIN_SECONDS;
  if (needed > ttlSeconds) {
    fail(`подготовка и прогон не укладываются в срок жизни токена (${ttlSeconds} с, нужно ${Math.ceil(needed)} с): `
      + 'уменьшите DURATION, USERS или HISTORY_DEPOSITS');
  }
}

export function prepare() {
  requireHealthy(params.accountUrl);
  requireHealthy(params.transferUrl);

  const started = Date.now();
  // отличает пользователей этого запуска от созданных прежними
  const run = crypto.randomUUID().slice(0, 8);
  const numbers = Array.from({ length: params.users }, (_, i) => i);
  const users = [];
  let ttlSeconds = 0;

  for (const batch of chunks(numbers, params.setupBatch)) {
    const registered = sendAll(batch.map((i) => request('POST', `${params.accountUrl}/auth/register`,
      { email: `load-${run}-${i}@example.com`, password: PASSWORD, firstName: 'Load', lastName: 'User' },
      'POST /auth/register')), 201, 'регистрация');
    ttlSeconds = registered[0].expiresIn;
    // если не хватает уже сейчас, незачем регистрировать остальных
    requireTokenOutlivesRun(started, ttlSeconds);

    const accounts = sendAll(registered.map((user) => request('POST', `${params.accountUrl}/accounts`,
      { currency: 'RUB' }, 'POST /accounts', user.accessToken)), 201, 'открытие счёта');
    accounts.forEach((account, i) => users.push({ token: registered[i].accessToken, accountId: account.id }));
  }

  for (let n = 0; n < params.historyDeposits; n++) {
    const amount = n === 0 ? FIRST_DEPOSIT : 1;
    for (const batch of chunks(users, params.setupBatch)) {
      sendAll(batch.map((user) => request('POST', `${params.accountUrl}/accounts/${user.accountId}/deposits`,
        { amount }, 'POST /accounts/{id}/deposits', user.token, crypto.randomUUID())), 201, 'пополнение');
    }
  }

  requireTokenOutlivesRun(started, ttlSeconds);
  console.log(`Подготовка завершена: пользователей ${users.length}, секунд ${Math.round((Date.now() - started) / 1000)}`);
  return { users };
}
