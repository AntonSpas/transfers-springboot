// Смешанная нагрузка: 50% чтение баланса, 30% переводы, 20% чтение истории.
// Запуск (сервисы уже работают): docker compose run --rm k6 run mixed.js
import { scenarioOptions, summary } from './lib/common.js';
import { balance, history, otherUser, randomIndex, transfer } from './lib/ops.js';
import { prepare } from './lib/setup.js';

export const options = scenarioOptions('mixed');

export function setup() {
  return prepare();
}

export default function (data) {
  const index = randomIndex(0, data.users.length);
  const user = data.users[index];
  const choice = Math.random();
  if (choice < 0.5) {
    balance(user);
  } else if (choice < 0.8) {
    transfer(user, otherUser(data.users, index));
  } else {
    history(user);
  }
}

export function handleSummary(data) {
  return summary('mixed', data);
}
