// Переводы между случайными счетами.
// Запуск (сервисы уже работают): docker compose run --rm k6 run transfers.js
import { scenarioOptions, summary } from './lib/common.js';
import { otherUser, randomIndex, transfer } from './lib/ops.js';
import { prepare } from './lib/setup.js';

export const options = scenarioOptions('transfers');

export function setup() {
  return prepare();
}

export default function (data) {
  const sender = randomIndex(0, data.users.length);
  transfer(data.users[sender], otherUser(data.users, sender));
}

export function handleSummary(data) {
  return summary('transfers', data);
}
