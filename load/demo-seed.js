// Демо-данные одной командой: три пользователя, счета и переводы в статусах COMPLETED, FAILED и REVERSED.
// Это не нагрузочный сценарий: всё делается один раз в setup(), итог печатает handleSummary().
//
// Запуск (сервисы уже работают):      docker compose run --rm k6 run demo-seed.js
// Дополнительно перевод в PENDING:    docker compose run --rm k6 run -e PENDING=true demo-seed.js
//   (скрипт попросит остановить account-service из второго терминала и дождётся этого)
//
// Повторный запуск безопасен: у каждого запуска свои адреса почты, прежние данные не меняются.
import http from 'k6/http';
import { sleep } from 'k6';
import exec from 'k6/execution';
import { params } from './lib/params.js';

const ACCOUNT = params.accountUrl;
const TRANSFER = params.transferUrl;
const PASSWORD = 'demo-password';
const CURRENCY = 'RUB';
const WITH_PENDING = __ENV.PENDING === 'true';
const STOP_WAIT_SECONDS = Number(__ENV.STOP_WAIT_SECONDS || 180);

export const options = {
  vus: 1,
  iterations: 1,
  setupTimeout: '6m',
};

function abort(message) {
  exec.test.abort(message);
  throw new Error(message);
}

function call(method, url, body, expectedStatus, what, token) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
    headers['Idempotency-Key'] = crypto.randomUUID();
  }
  const response = http.request(method, url, body === null ? null : JSON.stringify(body), { headers });
  if (response.status !== expectedStatus) {
    // тело успешного ответа /auth/* содержит токен, поэтому оно печатается только для прочих путей
    const details = url.includes('/auth/') && response.status < 300 ? '' : ` ${response.error || response.body}`;
    abort(`${what}: ожидался ответ ${expectedStatus}, получен ${response.status}${details}`);
  }
  return response.json();
}

function healthy(baseUrl) {
  return http.get(`${baseUrl}/actuator/health`, { timeout: '3s' }).status === 200;
}

function createUser(run, name) {
  const email = `demo-${run}-${name}@example.com`;
  const auth = call('POST', `${ACCOUNT}/auth/register`, { email, password: PASSWORD, firstName: 'Demo', lastName: 'User' }, 201, `регистрация ${name}`);
  const account = call('POST', `${ACCOUNT}/accounts`, { currency: CURRENCY }, 201, `счёт ${name}`, auth.accessToken);
  return { email, token: auth.accessToken, accountId: account.id };
}

function transfer(from, to, amount, expectedStatus, expectedState, what) {
  const result = call('POST', `${TRANSFER}/transfers`,
    { fromAccountId: from.accountId, toAccountId: to.accountId, amount, currency: CURRENCY },
    expectedStatus, what, from.token);
  if (result.status !== expectedState) {
    abort(`${what}: ожидался статус ${expectedState}, получен ${result.status} (перевод ${result.id}, `
      + `причина ${result.failureReason || 'нет'})`);
  }
  return result;
}

function waitUntilAccountServiceStops() {
  console.warn('Остановите account-service во втором терминале:  docker compose stop account-service');
  console.warn(`Жду остановки до ${STOP_WAIT_SECONDS} с...`);
  for (let waited = 0; waited < STOP_WAIT_SECONDS; waited += 2) {
    if (!healthy(ACCOUNT)) {
      return;
    }
    sleep(2);
  }
  abort(`account-service не остановлен за ${STOP_WAIT_SECONDS} с, перевод в PENDING не создан`);
}

export function setup() {
  for (const url of [ACCOUNT, TRANSFER]) {
    if (!healthy(url)) {
      abort(`${url} не отвечает. Сначала запустите сервисы: docker compose --profile apps up -d --build`);
    }
  }

  const run = crypto.randomUUID().slice(0, 8);
  const alice = createUser(run, 'alice');
  const bob = createUser(run, 'bob');
  const carol = createUser(run, 'carol');
  call('POST', `${ACCOUNT}/accounts/${alice.accountId}/deposits`, { amount: 10000 }, 201,
    'пополнение alice', alice.token);

  const completed = transfer(alice, bob, 1500, 201, 'COMPLETED', 'проведённый перевод');
  // у carol пустой счёт
  const failed = transfer(carol, bob, 500, 201, 'FAILED', 'перевод без денег');
  const toReverse = transfer(alice, bob, 700, 201, 'COMPLETED', 'перевод под возврат');
  const reversed = call('POST', `${TRANSFER}/transfers/${toReverse.id}/reversal`, null, 201,
    'возврат перевода', alice.token);
  if (reversed.status !== 'REVERSED') {
    abort(`возврат перевода: ожидался статус REVERSED, получен ${reversed.status}`);
  }

  let pending = null;
  if (WITH_PENDING) {
    waitUntilAccountServiceStops();
    pending = transfer(alice, bob, 300, 202, 'PENDING', 'перевод при остановленном account-service');
  }

  // токены в результат не попадают: он уходит в handleSummary
  return {
    emails: { alice: alice.email, bob: bob.email, carol: carol.email },
    completed: { id: completed.id, fee: Number(completed.fee) },
    failed: { id: failed.id, reason: failed.failureReason },
    reversed: { id: reversed.id },
    pending: pending ? { id: pending.id } : null,
  };
}

export default function () {
  // вся работа сделана в setup()
}

export function handleSummary(data) {
  const demo = data.setup_data;
  if (!demo || !demo.completed) {
    return { stdout: '\nДемо-данные не созданы, причина в ошибке выше.\n' };
  }
  const fee = demo.completed.fee > 0
    ? `комиссия ${demo.completed.fee} ${CURRENCY}, отправитель заплатил её сверх суммы`
    : 'без комиссии (как включить: TRANSFER_FEE_PERCENT в .env, см. README)';
  const lines = [
    '',
    '=== ДЕМО-ДАННЫЕ ГОТОВЫ ===',
    '',
    `Пользователи (пароль у всех: ${PASSWORD})`,
    `  ${demo.emails.alice}   отправитель, пополнен на 10000 ${CURRENCY}`,
    `  ${demo.emails.bob}     получатель`,
    `  ${demo.emails.carol}   пустой счёт`,
    '',
    'Переводы',
    `  COMPLETED  ${demo.completed.id}  alice -> bob, 1500 ${CURRENCY}, ${fee}`,
    `  FAILED     ${demo.failed.id}  carol -> bob, 500 ${CURRENCY}, ${demo.failed.reason}`,
    `  REVERSED   ${demo.reversed.id}  alice -> bob, 700 ${CURRENCY}, затем возврат`,
  ];
  if (demo.pending) {
    lines.push(
      `  PENDING    ${demo.pending.id}  alice -> bob, 300 ${CURRENCY}`,
      '',
      'Запустите account-service снова:  docker compose start account-service',
      'Перевод в PENDING доведёт фоновая задача, обычно за полторы-две минуты после запуска.',
    );
  }
  lines.push(
    '',
    'Спросить ассистента, что случилось с отказанным переводом (нужны запущенные payment-assistant и Ollama):',
    '  bash:',
    `    curl -s -X POST localhost:8084/diagnoses -H 'Content-Type: application/json' -d '{"transferId":"${demo.failed.id}"}'`,
    '  PowerShell:',
    `    Invoke-RestMethod -Method Post http://localhost:8084/diagnoses -ContentType 'application/json' -Body '{"transferId":"${demo.failed.id}"}'`,
    '',
  );
  return { stdout: lines.join('\n') };
}
