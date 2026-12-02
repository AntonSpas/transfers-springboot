// Все переводы идут одному получателю: конкуренция за блокировку строки его счёта.
// Запуск (сервисы уже работают): docker compose run --rm k6 run hot-recipient.js
import { scenarioOptions, summary } from './lib/common.js';
import { randomIndex, transfer } from './lib/ops.js';
import { prepare } from './lib/setup.js';

export const options = scenarioOptions('hot-recipient');

export function setup() {
  return prepare();
}

export default function (data) {
  // пользователь 0 только получает
  transfer(data.users[randomIndex(1, data.users.length)], data.users[0]);
}

export function handleSummary(data) {
  return summary('hot-recipient', data);
}
