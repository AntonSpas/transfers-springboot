// Общие настройки запуска и краткий итог, который удобно копировать целиком.
import { params } from './params.js';

export const GRACEFUL_STOP_SECONDS = 30;

// Имя сценария попадает в метку scenario: по ней прогоны различаются в Prometheus.
export function scenarioOptions(name) {
  return {
    scenarios: {
      [name]: {
        executor: 'constant-vus',
        vus: params.vus,
        duration: params.duration,
        gracefulStop: `${GRACEFUL_STOP_SECONDS}s`,
      },
    },
    // регистрация медленная из-за хэширования пароля
    setupTimeout: '10m',
    batch: params.setupBatch,
    batchPerHost: params.setupBatch,
    // пороги только на ошибки и проверки: целевые задержки не заданы
    thresholds: {
      http_req_failed: ['rate<0.01'],
      checks: ['rate>0.99'],
    },
    summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max', 'count'],
    // без системного тега url: в адресах есть UUID, и каждый стал бы отдельным рядом в Prometheus
    systemTags: ['status', 'method', 'name', 'check', 'error_code', 'scenario', 'group', 'expected_response'],
  };
}

function values(data, metric) {
  return data.metrics[metric] ? data.metrics[metric].values : null;
}

function durationLine(data, title, metric) {
  const v = values(data, metric);
  if (!v || !v.count) {
    return null;
  }
  const ms = (x) => x.toFixed(1);
  const rate = (v.count / params.durationSeconds).toFixed(1);
  return `${title}: запросов=${v.count} в_секунду=${rate} мс: avg=${ms(v.avg)} p50=${ms(v.med)} `
    + `p95=${ms(v['p(95)'])} p99=${ms(v['p(99)'])} max=${ms(v.max)}`;
}

function percent(data, metric) {
  const v = values(data, metric);
  return v ? `${(v.rate * 100).toFixed(2)}%` : 'нет данных';
}

function count(data, metric) {
  const v = values(data, metric);
  return v ? v.count : 0;
}

export function summary(scenario, data) {
  const crossed = [];
  for (const [name, metric] of Object.entries(data.metrics)) {
    for (const [expression, result] of Object.entries(metric.thresholds || {})) {
      if (!result.ok) {
        crossed.push(`${name}: ${expression}`);
      }
    }
  }
  const measured = ['transfer_duration', 'balance_duration', 'history_duration']
    .some((metric) => data.metrics[metric] && data.metrics[metric].values.count);
  const lines = [
    '=== РЕЗУЛЬТАТ ===',
    `сценарий=${scenario} users=${params.users} vus=${params.vus} duration=${params.duration} `
      + `history_deposits=${params.historyDeposits}`,
    durationLine(data, 'перевод', 'transfer_duration'),
    durationLine(data, 'баланс', 'balance_duration'),
    durationLine(data, 'история', 'history_duration'),
    data.metrics.transfer_duration
      ? `переводы: COMPLETED=${count(data, 'transfers_completed')} PENDING=${count(data, 'transfers_pending')} `
        + `FAILED=${count(data, 'transfers_failed')}`
      : null,
    // ошибки и проверки считаются по всем запросам, включая подготовку данных
    `ошибки_http=${percent(data, 'http_req_failed')} проверки=${percent(data, 'checks')}`,
    // без операций «соблюдённые пороги» вводили бы в заблуждение
    !measured ? 'ПРОГОН НЕ СОСТОЯЛСЯ: операций сценария не было, причина в ошибке рядом (обычно не прошла подготовка)'
      : crossed.length ? `пороги НАРУШЕНЫ: ${crossed.join('; ')}` : 'пороги соблюдены',
  ];
  return { stdout: `\n${lines.filter(Boolean).join('\n')}\n` };
}
