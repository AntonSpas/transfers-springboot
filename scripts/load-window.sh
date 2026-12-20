#!/usr/bin/env bash
# Окно проверки нагрузкой стадии 1 (задача 1.16). Выполняет все шаги подряд без участия человека
# и складывает результаты в каталог load-window-<дата>/.
#
# Запуск (Git Bash на Windows, из корня репозитория):
#   bash scripts/load-window.sh --clean
#
# Шаги:
#   1. Сборка образов (до 3 попыток), затем чистый старт: down -v и запуск с RATE_LIMIT_ENABLED=false
#      (сценарии k6 упёрлись бы в лимиты). Данные удаляются только после успешной сборки.
#   2. Прогрев: mixed.js, 1 минута (результат отдельно, в сравнения не идёт).
#   3. Проверка Kafka 4.1.2: transfers.js по 10 минут четыре раза, пауза 60 с (около 45 минут нагрузки);
#      отставание потребителя замеряется раз в минуту.
#   4. Ожидание опустошения отставания (до 15 минут). Отставание, которое не убывает, это повтор сбоя KAFKA-19888:
#      скрипт сохраняет журналы и остановки Redis-шага НЕ делает (окно одно на стадию, при сбое прогоны прекращаются).
#   5. Остановка Redis на 2 минуты посреди mixed.js (10 минут) при включённых, но огромных лимитах: Redis
#      вызывается на каждом запросе, 429 нет; проверяется fail-open из задачи 1.8.
#   6. Журналы, снимки метрик, сводка summary.txt и архив.
#
# Скрипт НЕ читает и НЕ печатает .env и keys/. Параметры нагрузки менять не нужно; при необходимости переменные
# окружения LOAD_RUNS, LOAD_DURATION, REDIS_DOWN_AFTER, REDIS_DOWN_FOR переопределяют значения ниже.
#
# Коды выхода: 0 всё прошло; 1 ошибка скрипта, порог k6 или проверка не прошли; 2 отставание Kafka не убывает
# (сбой повторился, дальнейшие шаги остановлены, журналы сохранены).

set -uo pipefail

# ----------------------------------------------------------------------------- параметры
RUNS="${LOAD_RUNS:-4}"                         # число запусков transfers.js
RUN_DURATION="${LOAD_DURATION:-10m}"           # длительность одного запуска (токен живёт 15 минут, дольше нельзя)
PAUSE_BETWEEN="${LOAD_PAUSE:-60}"              # пауза между запусками, секунды
USERS="${LOAD_USERS:-100}"
VUS="${LOAD_VUS:-20}"
DRAIN_TIMEOUT="${DRAIN_TIMEOUT:-900}"          # сколько ждать опустошения отставания после нагрузки, секунды
DRAIN_POLL=30                                  # период опроса отставания при ожидании, секунды
STUCK_POLLS=10                                 # столько опросов (5 минут) отставание не должно быть без убыли
LAG_POLL="${LAG_POLL:-60}"                     # период опроса отставания во время нагрузки, секунды
REDIS_RUN_DURATION="${REDIS_RUN_DURATION:-10m}"
REDIS_DOWN_AFTER="${REDIS_DOWN_AFTER:-240}"    # через сколько секунд после старта k6 остановить Redis (подготовка k6 1–2 минуты)
REDIS_DOWN_FOR="${REDIS_DOWN_FOR:-120}"        # сколько секунд Redis остановлен
HUGE_LIMIT=1000000                             # «огромный» лимит: правила включены, но не срабатывают
GROUP="notification-service"

export COMPOSE_PROJECT_NAME="${COMPOSE_PROJECT_NAME:-transfers}"
export MSYS_NO_PATHCONV=1                      # Git Bash иначе портит пути внутри docker exec

OUT=""
LAG_POLLER_PID=""
K6_PID=""
REDIS_STOPPED=0

# ----------------------------------------------------------------------------- функции

log() {
  local line
  line="$(date -Iseconds) $*"
  echo "$line"
  if [[ -n "$OUT" ]]; then
    echo "$line" >> "$OUT/events.log"
  fi
}

compose() {
  docker compose --profile apps --profile monitoring "$@"
}

# Сумма LAG по всем разделам из вывода kafka-consumer-groups --describe (stdin). Нет строк с числом: -1.
sum_lag() {
  awk -v g="$GROUP" '
    $1 == g && $6 ~ /^[0-9]+$/ { s += $6; n++ }
    END { if (n == 0) print -1; else print s }'
}

# Текущее отставание группы (сумма по разделам) или -1, если спросить не удалось.
kafka_lag() {
  timeout 60 docker compose exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh \
    --bootstrap-server localhost:9092 --describe --group "$GROUP" 2>/dev/null | sum_lag
}

# «Застряло»: опросов не меньше STUCK_POLLS + 1, отставание положительно и не меньше, чем STUCK_POLLS опросов назад.
# Аргументы: история отставаний (старые первыми). Код 0, если застряло.
is_stuck() {
  local n=$#
  if (( n < STUCK_POLLS + 1 )); then
    return 1
  fi
  local -a history=("$@")
  local last="${history[$((n - 1))]}"
  local before="${history[$((n - 1 - STUCK_POLLS))]}"
  if (( last > 0 && last >= before )); then
    return 0
  fi
  return 1
}

wait_healthy() {
  local deadline=$(( $(date +%s) + ${1:-600} ))
  while (( $(date +%s) < deadline )); do
    local ids bad=0 status id
    ids="$(compose ps -q 2>/dev/null)"
    if [[ -n "$ids" ]]; then
      for id in $ids; do
        status="$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "$id" 2>/dev/null)"
        if [[ "$status" != "healthy" && "$status" != "none" ]]; then
          bad=1
        fi
      done
      if (( bad == 0 )); then
        return 0
      fi
    fi
    sleep 5
  done
  log "ОШИБКА: не все сервисы стали healthy за ${1:-600} с"
  compose ps >> "$OUT/events.log" 2>&1
  return 1
}

# Снимок состояния: метрики трёх сервисов, docker stats, описание группы потребителей.
snapshot() {
  local label="$1" svc port
  mkdir -p "$OUT/snapshots"
  for pair in account:8081 transfer:8082 notification:8083; do
    svc="${pair%%:*}"
    port="${pair##*:}"
    curl -fsS --max-time 20 "http://localhost:$port/actuator/prometheus" > "$OUT/snapshots/$label-$svc.prom" 2>/dev/null \
      || echo "# недоступно" > "$OUT/snapshots/$label-$svc.prom"
  done
  docker stats --no-stream > "$OUT/snapshots/$label-docker-stats.txt" 2>&1
  timeout 60 docker compose exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh \
    --bootstrap-server localhost:9092 --describe --group "$GROUP" > "$OUT/snapshots/$label-consumer-group.txt" 2>&1
}

save_logs() {
  local label="$1" svc
  mkdir -p "$OUT/logs"
  for svc in account-service transfer-service notification-service kafka redis; do
    compose logs --no-color "$svc" 2>&1 | gzip > "$OUT/logs/$label-$svc.log.gz"
  done
}

restart_state() {
  docker inspect --format '{{.Name}} RestartCount={{.RestartCount}} OOMKilled={{.State.OOMKilled}}' \
    $(compose ps -q) 2>&1
}

start_lag_poller() {
  echo "time,lag" > "$OUT/lag.csv"
  (
    while true; do
      echo "$(date -Iseconds),$(kafka_lag)" >> "$OUT/lag.csv"
      sleep "$LAG_POLL"
    done
  ) &
  LAG_POLLER_PID=$!
}

stop_lag_poller() {
  if [[ -n "$LAG_POLLER_PID" ]]; then
    kill "$LAG_POLLER_PID" 2>/dev/null
    wait "$LAG_POLLER_PID" 2>/dev/null
    LAG_POLLER_PID=""
  fi
}

# k6: сценарий, метка, остальные параметры -e. Вывод результата в results-<метка>.txt, ошибки в k6-<метка>.err.
run_k6() {
  local scenario="$1" label="$2" duration="$3"
  shift 3
  log "k6 $scenario ($label), DURATION=$duration"
  docker compose run --rm -T k6 run --quiet -o experimental-prometheus-rw \
    -e USERS="$USERS" -e VUS="$VUS" -e DURATION="$duration" "$@" "$scenario.js" \
    > "$OUT/results-$label.txt" 2> "$OUT/k6-$label.err"
  local code=$?
  echo "$label exit=$code" >> "$OUT/k6-exit-codes.txt"
  log "k6 $label завершён, код выхода $code"
  return $code
}

cleanup() {
  stop_lag_poller
  if (( REDIS_STOPPED == 1 )); then
    log "прерывание: возвращаю Redis"
    compose start redis >/dev/null 2>&1
  fi
}

collect_evidence() {
  log "Сохраняю доказательства (журналы, описание группы дважды с интервалом минуты, состояние контейнеров)"
  save_logs "evidence"
  snapshot "evidence-1"
  sleep 60
  snapshot "evidence-2"
  restart_state > "$OUT/restart-state-evidence.txt"
}

kafka_error_count() {
  compose logs --no-color kafka 2>&1 | grep -c -e "HighWatermarkUpdate" -e "Histogram recorded value cannot be negative"
}

# ----------------------------------------------------------------------------- основной ход

main() {
  if [[ "${1:-}" != "--clean" ]]; then
    echo "Скрипт начинает с 'docker compose down -v': все локальные данные проекта (базы, топики Kafka, метрики) будут удалены."
    echo "Если это нужно, запустите: bash scripts/load-window.sh --clean"
    exit 1
  fi
  if [[ ! -f docker-compose.yml ]]; then
    echo "Запускайте из корня репозитория."
    exit 1
  fi

  OUT="load-window-$(date +%Y%m%d-%H%M%S)"
  mkdir -p "$OUT"
  trap cleanup EXIT
  trap 'log "получен сигнал прерывания"; exit 130' INT TERM

  local failures=0 kafka_state="не проверено" redis_state="не проверено"

  log "Окно проверки нагрузкой, каталог $OUT, проект Compose $COMPOSE_PROJECT_NAME"
  {
    echo "коммит: $(git rev-parse --short HEAD 2>/dev/null || echo неизвестен)"
    echo "незакоммиченных путей: $(git status --short 2>/dev/null | wc -l)"
    docker version --format 'docker {{.Server.Version}}' 2>&1
    docker compose version 2>&1
    echo "параметры: RUNS=$RUNS RUN_DURATION=$RUN_DURATION USERS=$USERS VUS=$VUS REDIS_RUN_DURATION=$REDIS_RUN_DURATION REDIS_DOWN_AFTER=$REDIS_DOWN_AFTER REDIS_DOWN_FOR=$REDIS_DOWN_FOR"
  } > "$OUT/env.txt" 2>&1

  # --- 1. чистый старт, лимиты выключены
  log "1. Сборка образов (до 3 попыток, по одному образу за раз: сеть до Maven Central бывает нестабильной)"
  local attempt built=0
  for attempt in 1 2 3; do
    if COMPOSE_PARALLEL_LIMIT=1 compose build >> "$OUT/build.log" 2>&1; then
      built=1
      break
    fi
    log "сборка не удалась (попытка $attempt из 3), подробности в build.log"
    sleep 30
  done
  if (( built == 0 )); then
    log "ОШИБКА: образы не собраны, данные стенда не тронуты (down -v не выполнялся). Проверьте сеть и повторите запуск."
    exit 1
  fi
  log "1. Чистый старт (down -v, запуск), RATE_LIMIT_ENABLED=false"
  compose down -v >> "$OUT/events.log" 2>&1
  if ! RATE_LIMIT_ENABLED=false compose up -d >> "$OUT/events.log" 2>&1; then
    log "ОШИБКА: стенд не поднялся, подробности в events.log"
    exit 1
  fi
  wait_healthy 900 || exit 1
  compose images > "$OUT/images.txt" 2>&1
  snapshot "00-start"

  # --- 2. прогрев
  log "2. Прогрев (mixed.js, 1 минута)"
  run_k6 mixed "warmup" 1m || log "ПРЕДУПРЕЖДЕНИЕ: прогрев завершился с ошибкой, смотрите k6-warmup.err"

  # --- 3. нагрузка для проверки Kafka
  log "3. Нагрузка transfers.js: $RUNS запусков по $RUN_DURATION"
  start_lag_poller
  local n
  for (( n = 1; n <= RUNS; n++ )); do
    if ! run_k6 transfers "transfers-$n" "$RUN_DURATION"; then
      failures=$((failures + 1))
    fi
    snapshot "transfers-$n-end"
    if (( n < RUNS )); then
      sleep "$PAUSE_BETWEEN"
    fi
  done
  local load_end
  load_end="$(date -Iseconds)"
  log "Нагрузка закончена ($load_end)"

  # --- 4. отставание потребителя после нагрузки
  log "4. Ожидание опустошения отставания (до ${DRAIN_TIMEOUT} с)"
  echo "time,lag" > "$OUT/drain.csv"
  local -a history=()
  local lag waited=0 drained=0 stuck=0
  while (( waited <= DRAIN_TIMEOUT )); do
    lag="$(kafka_lag)"
    echo "$(date -Iseconds),$lag" >> "$OUT/drain.csv"
    if [[ "$lag" == "0" ]]; then
      drained=1
      break
    fi
    if [[ "$lag" != "-1" ]]; then
      history+=("$lag")
      if is_stuck "${history[@]}"; then
        stuck=1
        break
      fi
    fi
    sleep "$DRAIN_POLL"
    waited=$((waited + DRAIN_POLL))
  done
  stop_lag_poller
  snapshot "after-drain"
  local kafka_errors
  kafka_errors="$(kafka_error_count)"
  log "Ошибок координатора в журнале брокера (HighWatermarkUpdate): $kafka_errors"

  if (( drained == 1 && kafka_errors == 0 )); then
    kafka_state="отставание опустело, ошибок координатора нет"
  elif (( drained == 1 )); then
    kafka_state="отставание опустело, НО в журнале брокера $kafka_errors строк об ошибке координатора"
    failures=$((failures + 1))
  else
    if (( stuck == 1 )); then
      kafka_state="ОТСТАВАНИЕ НЕ УБЫВАЕТ (повтор сбоя): последнее значение ${lag}"
    else
      kafka_state="отставание не опустело за ${DRAIN_TIMEOUT} с (последнее значение ${lag})"
    fi
    log "$kafka_state"
    collect_evidence
    {
      echo "Окно остановлено: $kafka_state"
      echo "Остановка Redis не выполнялась."
    } > "$OUT/summary.txt"
    tar czf "$OUT.tgz" "$OUT" 2>/dev/null
    log "Сохранено в $OUT и $OUT.tgz. Стенд НЕ остановлен: не перезапускайте его до разбора. Код выхода 2."
    exit 2
  fi
  save_logs "after-kafka-phase"

  # --- 5. остановка Redis посреди mixed.js
  log "5. Redis: лимиты включены и огромные, mixed.js $REDIS_RUN_DURATION, Redis остановлен через $REDIS_DOWN_AFTER с на $REDIS_DOWN_FOR с"
  RATE_LIMIT_ENABLED=true \
  RATE_LIMIT_LOGIN_LIMIT=$HUGE_LIMIT RATE_LIMIT_REGISTER_LIMIT=$HUGE_LIMIT RATE_LIMIT_REFRESH_LIMIT=$HUGE_LIMIT \
  RATE_LIMIT_LOOKUP_LIMIT=$HUGE_LIMIT RATE_LIMIT_TRANSFER_LIMIT=$HUGE_LIMIT \
    compose up -d account-service transfer-service >> "$OUT/events.log" 2>&1
  wait_healthy 600 || exit 1
  snapshot "redis-0-before"

  run_k6 mixed "redis" "$REDIS_RUN_DURATION" &
  K6_PID=$!
  sleep "$REDIS_DOWN_AFTER"
  snapshot "redis-1-before-stop"
  log "Останавливаю Redis"
  compose stop redis >> "$OUT/events.log" 2>&1
  REDIS_STOPPED=1
  sleep $(( REDIS_DOWN_FOR / 2 ))
  {
    echo "--- $(date -Iseconds) Redis остановлен, середина паузы"
    echo "account /actuator/health: $(curl -s -o /dev/null -w '%{http_code}' --max-time 20 http://localhost:8081/actuator/health)"
    echo "transfer /actuator/health: $(curl -s -o /dev/null -w '%{http_code}' --max-time 20 http://localhost:8082/actuator/health)"
  } >> "$OUT/events.log"
  snapshot "redis-2-during-outage"
  sleep $(( REDIS_DOWN_FOR - REDIS_DOWN_FOR / 2 ))
  log "Запускаю Redis"
  compose start redis >> "$OUT/events.log" 2>&1
  REDIS_STOPPED=0
  sleep 60
  snapshot "redis-3-after-restart"
  if wait "$K6_PID"; then
    redis_state="k6 завершился без нарушения порогов (проверьте results-redis.txt и метрики rate_limit_errors в снимках)"
  else
    redis_state="k6 вернул ненулевой код: пороги нарушены или запуск прерван, смотрите results-redis.txt и k6-redis.err"
    failures=$((failures + 1))
  fi
  K6_PID=""
  save_logs "after-redis-phase"

  # --- 6. возврат обычных значений и сводка
  log "6. Возвращаю обычные значения лимитов"
  compose up -d account-service transfer-service >> "$OUT/events.log" 2>&1
  restart_state > "$OUT/restart-state.txt"

  {
    echo "Окно закончено: $(date -Iseconds)"
    echo "Kafka: $kafka_state"
    echo "Redis: $redis_state"
    echo "Ненулевых кодов k6 и проверок: $failures (см. k6-exit-codes.txt)"
    echo
    echo "Коды выхода k6:"
    cat "$OUT/k6-exit-codes.txt" 2>/dev/null
    echo
    echo "Состояние контейнеров:"
    cat "$OUT/restart-state.txt"
    echo
    echo "Метрики ограничения частоты (последний снимок после рестарта Redis):"
    grep -h -e '^rate_limit' "$OUT"/snapshots/redis-3-after-restart-account.prom \
      "$OUT"/snapshots/redis-3-after-restart-transfer.prom 2>/dev/null
  } > "$OUT/summary.txt"
  tar czf "$OUT.tgz" "$OUT" 2>/dev/null
  log "Готово. Пришлите архив $OUT.tgz (или каталог $OUT) и скриншот дашборда «Transfers: обзор» за время окна."
  if (( failures > 0 )); then
    exit 1
  fi
  exit 0
}

# Функции можно подключать из тестов (source) без запуска окна.
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  main "$@"
fi
