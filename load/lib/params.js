// Параметры сценариев из переменных окружения (в Compose: docker compose ... run --rm -e VUS=50 k6 run ...).
// Неверное значение останавливает запуск сразу, до подготовки данных.

function integer(name, fallback, min) {
  const raw = __ENV[name];
  if (raw === undefined || raw === '') {
    return fallback;
  }
  const value = Number(raw);
  if (!Number.isInteger(value) || value < min) {
    throw new Error(`${name} должен быть целым числом не меньше ${min}, получено: ${raw}`);
  }
  return value;
}

// Длительность в формате k6 из часов, минут и секунд: 90s, 2m, 1m30s.
function seconds(name, text) {
  const match = /^(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s)?$/.exec(text);
  const total = match ? Number(match[1] || 0) * 3600 + Number(match[2] || 0) * 60 + Number(match[3] || 0) : 0;
  if (total <= 0) {
    throw new Error(`${name} задаётся как 90s, 2m или 1m30s, получено: ${text}`);
  }
  return total;
}

const duration = __ENV.DURATION || '2m';

export const params = {
  accountUrl: __ENV.ACCOUNT_URL || 'http://localhost:8081',
  transferUrl: __ENV.TRANSFER_URL || 'http://localhost:8082',
  // сколько пользователей (у каждого один счёт в RUB) создаётся при подготовке
  users: integer('USERS', 100, 2),
  // число виртуальных пользователей: каждый шлёт следующий запрос сразу после ответа на предыдущий
  vus: integer('VUS', 20, 1),
  duration,
  durationSeconds: seconds('DURATION', duration),
  // сколько пополнений получает каждый счёт: столько строк в истории до начала нагрузки
  historyDeposits: integer('HISTORY_DEPOSITS', 20, 1),
  // сколько запросов подготовки идёт одновременно
  setupBatch: integer('SETUP_BATCH', 10, 1),
};
