// Чтение первой страницы истории операций (20 записей).
// Запуск (сервисы уже работают): docker compose run --rm k6 run history.js
import { scenarioOptions, summary } from './lib/common.js';
import { history, randomIndex } from './lib/ops.js';
import { prepare } from './lib/setup.js';

export const options = scenarioOptions('history');

export function setup() {
  return prepare();
}

export default function (data) {
  history(data.users[randomIndex(0, data.users.length)]);
}

export function handleSummary(data) {
  return summary('history', data);
}
