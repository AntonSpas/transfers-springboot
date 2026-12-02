// Чтение баланса случайного счёта его владельцем.
// Запуск (сервисы уже работают): docker compose run --rm k6 run balance.js
import { scenarioOptions, summary } from './lib/common.js';
import { balance, randomIndex } from './lib/ops.js';
import { prepare } from './lib/setup.js';

export const options = scenarioOptions('balance');

export function setup() {
  return prepare();
}

export default function (data) {
  balance(data.users[randomIndex(0, data.users.length)]);
}

export function handleSummary(data) {
  return summary('balance', data);
}
