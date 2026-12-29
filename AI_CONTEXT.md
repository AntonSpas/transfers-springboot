# AI_CONTEXT — контекст проекта transfers-springboot

Актуальность: на 2026-12-29. Реализованы веб-клиент `web/` (стадия 2, решения 125–133), три сервиса, доработки надёжности (решения 57–68), OpenAPI и Swagger UI в account-service и transfer-service (решения 69–70), Prometheus, алерты и Grafana (решения 71–77), сценарии k6 (решения 78–80), двойная запись ledger (решения 81–84) и её сверка с метриками, алертами и панелями (решения 85–88), замеры и подбор пула (решения 89–91), кэш баланса в Redis (решения 92–97), образ Kafka 4.1.2 и алерт на неубывающее отставание потребителя (решения 98–99), комиссии и возврат перевода (решения 100–107), payment-assistant с диагностикой в сервисах ядра, MCP, разбором моделью и evals (решения 108–115), стадия 1 «до локального фронта»: refresh-токены, ограничение частоты на Redis, уведомление отправителю, публичный API уведомлений, список переводов, поиск получателя, контрактные тесты событий и окно нагрузки (решения 116–124). `mvn verify` и ручные проверки автор подтверждал по этапам (раздел 8). Окно нагрузки 2026-12-20 на Kafka 4.1.2 сбоя потребителя не показало; один прогон не доказательство (решение 124).

---

## 1. Правила работы для ИИ

Правила вынесены в [`AGENTS.md`](AGENTS.md) (читают и ИИ-агенты в IDE).

## 2. Технологии и версии

| Что | Значение |
|---|---|
| Язык / сборка | Java 21, Maven (multi-module), groupId `io.moneyflow`, корневой artifactId `transfers-springboot`, версия `0.1.0-SNAPSHOT` |
| Spring Boot | **3.5.16** — последний релиз ветки 3.5 в open source; переход на 4.x — отдельная задача |
| payment-assistant | Spring Boot **4.2.0** (родитель `spring-boot-starter-parent`), Spring AI **2.1.0** (BOM), MCP Java SDK через `spring-ai-starter-mcp-server-webmvc` (Streamable HTTP), Ollama `qwen3.5:9b` через `spring-ai-starter-model-ollama`; Jackson 3 (`tools.jackson`); вне `<modules>` корневого `pom.xml`, свой шаг в CI. Версии и имена свойств Boot 4 и Spring AI сверялись с документацией 2026-12-12 |
| БД | PostgreSQL 17 (`postgres:17`), миграции Flyway (`flyway-core` + `flyway-database-postgresql`) |
| Пул соединений | HikariCP (автоконфигурация Boot), `maximum-pool-size: 10` задан явно, `lock_timeout = 5s` через `connection-init-sql` |
| Брокер | Apache Kafka 4.1.2 (`apache/kafka:4.1.2`, KRaft, один узел) |
| Kafka-клиент / тесты | `spring-kafka` (версия Boot 3.5.16), продюсер `acks=all`, идемпотентный; тесты: `org.testcontainers:kafka`, `org.testcontainers.kafka.KafkaContainer`, образ `apache/kafka:4.1.2` |
| Кэш | Redis 8 (`redis:8.10-alpine`): контейнер в Compose есть; используется кэшем баланса в account-service (решения 92–97) и счётчиками ограничения частоты в account-service и transfer-service (решение 117); память общая: `maxmemory 128mb`, политика `noeviction` |
| Образы приложений | сборка `maven:3.9-eclipse-temurin-21`, запуск `eclipse-temurin:21-jre` |
| Тесты | JUnit 5, Testcontainers (через `spring-boot-testcontainers`, `@ServiceConnection`) |
| Описание API | springdoc `springdoc-openapi-starter-webmvc-ui` 2.10.0 (версия в корневом `pom.xml`, свойство `springdoc.version`; для Boot 4 нужна ветка 3.x) |
| Метрики | Actuator + Micrometer Prometheus; включены виртуальные потоки (`spring.threads.virtual.enabled=true`) |
| Веб-клиент (`web/`) | Node 26 (`engines` >=22.22), React 19.3.1, TypeScript 6.0.3 strict, Vite 8, Mantine 9.9.1, react-router 8.5.5, TanStack Query 5, `openapi-fetch`; `vite-plugin-pwa` 2.0.0; тесты Vitest 5 и Playwright 1.66.1. Точные версии в `web/package.json` |

Репозиторий: https://github.com/AntonSpas/transfers-springboot

## 3. Архитектура

```
Браузер (web/) ──прокси Vite──▶ account-service, transfer-service, notification-service

Клиент ──JWT──▶ transfer-service ──REST──▶ account-service
                     │ (transfers, outbox)      (users, accounts, проводки, выдача JWT)
                     └──Kafka: transfers.events.v1──▶ notification-service
```

| Модуль | Назначение | БД | Порт IDE / хост Docker |
|---|---|---|---|
| `account-service` | пользователи, счета, проводки, аудит, выдача JWT | `account_db` | 8081 / 8081 |
| `transfer-service` | приём переводов, идемпотентность, оркестрация, outbox, публикация событий | `transfer_db` | 8082 / 8082 |
| `notification-service` | потребление событий, уведомления | `notification_db` | 8083 / 8083 |
| `payment-assistant` | диагностика переводов (только чтение, Ollama, MCP); вне `<modules>`, Boot 4.2 | — | 8084 (только 127.0.0.1), в Compose нет |
| `events-contract` | records событий + константы топиков/типов, без зависимостей и логики | — | — |

`web/` — веб-клиент, не модуль Maven и не сервис Compose: в разработке его отдаёт Vite (5173, preview 4173). Размещение за обратным прокси — стадия 3.

Внутри контейнеров все сервисы слушают 8080 (`SERVER_PORT=8080` задан в Dockerfile); межсервисные вызовы идут на `http://account-service:8080`.

### Роли сервисов

- **account-service** — владелец балансов и проводок: атомарно выполняет списание и зачисление, проверяет баланс и владельца счёта. О Kafka не знает.
- **transfer-service** — оркестратор: публичное API переводов, идемпотентность клиента, статус перевода, вызов account-service с таймаутами и повтором, фоновое добивание зависших `PENDING` с пределом (реализовано), outbox с «парковкой» и очисткой и публикация событий в Kafka (реализовано). Лимит создания перевода на пользователя на Redis реализован (решение 117); холды и проверки остаются опциональными расширениями.
- **notification-service** — потребитель событий: по каждому событию не больше одного уведомления на пользователя (дубли отсекает `UNIQUE (source_event_id, user_id)`, решение 118), затем dispatcher «отправляет» его через заменяемый канал (заглушка с логом) с повторами; необработанные сообщения после повторов уходят в DLT `transfers.events.v1.DLT`; неудачные уведомления можно вернуть в очередь через `/internal/notifications/**`.

- **payment-assistant** — отдельный сервис только на чтение: по `transferId` получает перевод, журналы ledger и уведомление через `GET /internal/diagnostics/**` и ставит диагноз (один код из 14). Ничего не пишет, у ядра никаких других путей не использует.

Порядок одного перевода: проверить JWT → вставить `transfer` в статусе `PENDING` (при дубле ключа вернуть существующий) → вызвать account-service (вне транзакции БД) → в короткой транзакции выставить `COMPLETED`/`FAILED` и в той же транзакции записать событие в `outbox_events` (только при реальном переходе); отдельный проход publisher отправляет его в Kafka. Сбой между вызовом и записью статуса закрывается повтором того же `transferId`: account-service идемпотентен.

### Ключевые решения

(подробности и причины — в `docs/decisions.md`)

1. Один контейнер Postgres, **три отдельные базы**; у каждого сервиса своя роль, `CONNECT` у PUBLIC отозван — сервис видит только свою базу. Проверено на тестовом PostgreSQL.
2. Flyway-миграции **в каждом сервисе** (`src/main/resources/db/migration`). Hibernate: `ddl-auto: validate`.
3. Внешних ключей между базами нет; чужие идентификаторы — обычные UUID.
4. Перевод выполняется **одной локальной транзакцией в account-service** (`POST /internal/transfers`), чтобы не нужны были распределённые транзакции. transfer-service оркестрирует: создаёт `transfer` (PENDING), вызывает account-service, ставит COMPLETED/FAILED, пишет событие в outbox.
5. **Идемпотентность на четырёх уровнях:**
   - клиент → transfer-service: `UNIQUE (initiator_id, idempotency_key)` в `transfers` (+ обработка дубля в коде, сравнение параметров запроса);
   - transfer-service → account-service: `UNIQUE (transfer_id, type)` в `account_transactions`;
   - клиент → account-service (пополнения): обязательный `Idempotency-Key`, уникальный индекс `(account_id, idempotency_key)`;
   - Kafka → notification-service: `UNIQUE (source_event_id)` в `notifications`.
6. **Transactional outbox:** событие пишется в `outbox_events` в той же транзакции, что и перевод; отдельный publisher (`@Scheduled`, `FOR UPDATE SKIP LOCKED`) отправляет в Kafka и ставит `published_at`. Доставка at-least-once, консьюмер идемпотентен. Реализовано в transfer-service (решения 38–45 в `docs/decisions.md`).
7. **Защита от гонок:** основная — пессимистичная блокировка `SELECT ... FOR UPDATE`; `@Version` — страховка от забытой блокировки; перевод блокирует оба счёта одним запросом в порядке `id` (нет deadlock встречных переводов); `CHECK (balance >= 0)` — последний рубеж. Проверка повтора идемпотентной операции делается **после** блокировки счёта.
8. `account_transactions` и `audit_log` неизменяемы (триггеры запрещают UPDATE/DELETE); исправления — новыми записями.
9. **События:** один топик `transfers.events.v1`, тип события в заголовке Kafka `event-type` (`TransferCompleted`, `TransferFailed`, `TransferReversed`). Правила контракта: только добавлять необязательные поля; несовместимое изменение — новый топик `v2`. `TransferCompleted` содержит необязательное `toOwnerId` (получатель), `TransferFailed` владельцев не содержит. Заголовки: `event-type` и `event-id` (= `event_id`), имена обоих заданы в `EventTypes` (решение 63). Ключ сообщения — id перевода.
10. Холды, лимиты, конвертация валют — **опциональные расширения**, в базовую версию не входят. Двойная запись (ledger) реализована (решения 81–88), кэш баланса в Redis тоже (решения 92–97).
11. **Временные сбои конкуренции** (таймаут блокировки, deadlock, конфликт версий) отдаются как **503 + `Retry-After: 1`**, коды `RESOURCE_BUSY` / `CONCURRENT_MODIFICATION`. Клиентское правило: 503 = повтори с тем же ключом. 409 остаётся только за конфликтом параметров (`TRANSFER_CONFLICT`, `IDEMPOTENCY_KEY_REUSED`), он повтором не лечится.
12. **Защита `/internal/**` — общий секрет** в заголовке `X-Internal-Token` (переменная `INTERNAL_API_TOKEN`), отдельная цепочка безопасности; пользовательский JWT доступа к `/internal` не даёт. Путь развития — сервисный JWT.
13. **transfer-service** (решения 29–37 в `docs/decisions.md`): JWT только по публичному ключу; явные короткие транзакции и вызов account-service вне транзакции; 4xx account-service 401/400/409 это 502 и `PENDING`, а не `FAILED`; идемпотентность клиента на уникальном индексе с перехватом нарушения; 404 раньше 403 и без обхода для ADMIN; фоновое добивание с `SKIP LOCKED` и флагом; Redis убран, вернётся для лимитов.
14. **transfer-service: outbox и Kafka** (решения 38–45): событие пишется в транзакции финализации и только при реальном переходе (одно событие на перевод); `toOwnerId` добавлен в `TransferCompleted`; publisher выбирает и отправляет партию в одной транзакции с `SKIP LOCKED` (осознанное исключение из правила «внешний вызов вне транзакции»), при первой ошибке проход прекращается; продюсер с ограниченными таймаутами; флаг `OUTBOX_ENABLED`; события, отвергаемые из-за них самих, «паркуются», отправленные удаляются по сроку (решения 61, 62); DLQ нет.
15. **notification-service** (решения 46–60): успех: получатель — `toOwnerId` (при `null` его уведомления нет), отправитель — `initiatorId` (`TRANSFER_SENT`, решение 118, заменяет решение 46), неуспех — `initiatorId`; дедупликация нативным `INSERT ... ON CONFLICT (source_event_id, user_id) DO NOTHING` (`processed_events` не используется); одно сообщение — одна транзакция, `ack-mode=RECORD`; тип события по заголовку `event-type`, String-десериализаторы; `EventParseException` сразу в DLT, остальное — 10 повторов (1 с × 2, максимум 30 с, всего 181 с) и DLT; блокирующие повторы (партиция стоит ради порядка); dispatcher захватывает партию с арендой и отправляет вне транзакции; 5 попыток отправки, затем `FAILED` и ручной возврат через `/internal` с `X-Internal-Token`; счётчики и ERROR при отправке в DLT; выключатели `CONSUMER_ENABLED` и `DISPATCH_ENABLED`.
16. **Доработки надёжности** (решения 61–68): «парковка» и очистка outbox; `event-id` в контракте; добивание `PENDING` по давности попытки с пределом и без автоматического `FAILED`; таймаут чтения клиента account-service 8 с; точность суммы по `minor_units` (422 `INVALID_AMOUNT_PRECISION`); `GET /accounts`; у transfer-service и notification-service в Compose нет зависимости от Redis.
17. **Наблюдаемость, ledger и кэш баланса** (решения 71–99): Prometheus, Grafana, алерты и k6 (71–80); двойная запись и сверка (81–88); замеры (89–91, 97); кэш баланса в Redis: только `GET` баланса, запись после коммита с проверкой `version` (Lua), сбой Redis не ломает сервис и не влияет на health, `BALANCE_CACHE_ENABLED=false` отключает (92–96); сбой потребителя notification-service объяснён ошибкой Kafka 4.1.1, образ 4.1.2 (98–99).
18. **Комиссии и возврат** (решения 100–107): комиссию платит отправитель сверху (`amount + fee`), в ledger это третья запись журнала для системного `FEES`; возврат полный и один раз, журнал `REVERSAL` с точно обратными записями (триггер БД), статус `REVERSED` только из `COMPLETED`, событие `TransferReversed`, уведомление получателю; сверка получила проверку `reversal`.
19. **Подготовка бэкенда к веб-клиенту, стадия 1 плана фронта** (решения 116–124): refresh-токены с ротацией и цепочкой (116); ограничение частоты на Redis, fail-open (117); уведомление отправителю (118); `GET /notifications` по JWT (119); `GET /transfers` с направлением и `to_owner_id` (120); поиск получателя по почте (121); контрактные тесты событий (122); проверка сбоя до `markReversed` (123); итог окна нагрузки (124).
20. **Веб-клиент, стадия 2 плана фронта** (решения 125–133): каркас и вид (125); прокси и типы из OpenAPI (126); деньги (127); сессия (128); отправка и статус перевода (129); история и возврат (130); уведомления (131); PWA (132); сквозные тесты и CI (133). Java-код стадия не меняла.

### Формат ошибок account-service

Все ошибки: `{ timestamp, status, code, message, violations[] }` (`ApiError`; `violations` только при `VALIDATION_FAILED`). Стандартные ошибки Spring MVC (битый JSON, неверный UUID, нет заголовка) остаются 4xx с кодом `BAD_REQUEST`. Непредвиденное — 500 `INTERNAL_ERROR` без деталей наружу.

### JWT (реализовано в account-service)

- Выдача: `POST /auth/register` (201) и `POST /auth/login` (200) возвращают `{userId, accessToken, tokenType, expiresIn}`. Пароли — BCrypt, 8–72 символа и ≤72 байт UTF-8; одинаковый 401 `INVALID_CREDENTIALS` для неизвестного email и неверного пароля (с фиктивным хэшем для выравнивания времени); дубль email — 409 `EMAIL_ALREADY_REGISTERED`.
- Токен: RS256, 15 минут (`app.jwt.access-token-ttl`), claims `sub` = User.id, `roles` (→ `ROLE_*`), `iat`, `exp`. JWKS нет. Refresh-токены: решение 116, `POST /auth/refresh` и `/auth/logout`, cookie `refresh_token`. Декодер закреплён за RS256.
- Ключи: PEM (закрытый PKCS#8, открытый X.509, RSA ≥2048, пара должна совпадать) по путям `JWT_PRIVATE_KEY_PATH` / `JWT_PUBLIC_KEY_PATH`, без значений по умолчанию, fail-fast при старте. Файловый `JwtKeyPair` — `@Lazy`; в тестах подменяется парой в памяти (`JwtTestConfig`, `@Primary`). `scripts/gen-keys.sh` → `keys/` (в `.gitignore`). Compose монтирует `./keys:/keys:ro` в account-service и задаёт пути `/keys/...`. Для IDE/Maven пути лежат в `.env` (абсолютные, прямые слэши; Spring читает его через `spring.config.import`).
- transfer-service проверяет токен по **публичному** ключу (`spring-boot-starter-oauth2-resource-server`, `NimbusJwtDecoder.withPublicKey`, RS256, `JWT_PUBLIC_KEY_PATH` без значения по умолчанию); закрытый ключ только у account-service. В Compose transfer-service монтируется один файл `./keys/public.pem:/keys/public.pem:ro`.
- Безопасность: две цепочки — `InternalSecurityConfig` (`/internal/**`, `@Order(1)`) и `SecurityConfig` (`@Order(2)`, `oauth2ResourceServer`); `ApiErrorSecurityHandler` отдаёт 401 `UNAUTHORIZED` (+`WWW-Authenticate: Bearer`) и 403 `FORBIDDEN` как `ApiError`. `/auth/register` и `/auth/login` игнорируют заголовок `Authorization`.
- Владение: владелец = `sub` (`CurrentUser`); чужой счёт — 403, несуществующий — 404 (существование проверяется первым); роль ADMIN обхода не даёт. Пополнение — только владелец, проверка под `FOR UPDATE` до идемпотентного повтора. Внутренний перевод: `initiatorId` проверяется сразу после блокировки счетов (до поиска получателя, валюты и повтора). Ответ перевода содержит `fromOwnerId`, `toOwnerId`.
- Аудит: `actor_id` = пользователь/инициатор, NULL только у системных действий.

## 4. API и поведение сервисов

### API account-service (реализовано)

Все, кроме `/auth/*`, `/actuator/health/**`, `/actuator/prometheus` и `/internal/**`, требуют `Authorization: Bearer <JWT>`; без него — 401 `UNAUTHORIZED`.

| Метод и путь | Назначение | Ответы |
|---|---|---|
| `POST /auth/register` `{email, password}` | регистрация + токен | 201; 409 `EMAIL_ALREADY_REGISTERED`; 400 `VALIDATION_FAILED`, `INVALID_PASSWORD` |
| `POST /auth/login` `{email, password}` | вход | 200; 401 `INVALID_CREDENTIALS`; 400 |
| `POST /auth/refresh` (без тела; cookie `refresh_token`) | выдать новую пару: ротация, новый access-токен в теле `{userId, accessToken, tokenType, expiresIn}`, новая cookie (`HttpOnly`, `SameSite=Strict`, `Path=/auth`) | 200; 401 `INVALID_REFRESH_TOKEN` (любой отказ, cookie удаляется); 429 `RATE_LIMITED` |
| `POST /auth/logout` | отозвать цепочку refresh-токенов, удалить cookie | 204 всегда (и без cookie) |
| `GET /accounts/lookup?email=&currency=` | найти счёт получателя по почте и валюте (решение 121); только JWT, `Cache-Control: no-store` | 200 `{accountId, currency}`; 404 `RECIPIENT_NOT_FOUND` (единый отказ); 400 `VALIDATION_FAILED`; 429 `RATE_LIMITED`; 401 |
| `POST /accounts` `{currency}` | создать счёт текущего пользователя | 201 + `Location`; 422 `CURRENCY_NOT_SUPPORTED`; 400 `VALIDATION_FAILED`; 401 |
| `GET /accounts` | счета текущего пользователя (по валюте, времени открытия, id), без пагинации | 200, список (может быть пустым); 401 |
| `GET /accounts/{id}` | счёт с балансом | 200; 403 `FORBIDDEN` (чужой); 404 `ACCOUNT_NOT_FOUND` |
| `GET /accounts/{id}/balance` | баланс (может отдаваться из кэша Redis: решения 92–97) | 200; 403; 404 |
| `POST /accounts/{id}/deposits` `{amount}` + заголовок `Idempotency-Key` (обязателен, ≤100 символов) | пополнить (только владелец) | 201 (выполнено), 200 (повтор того же ключа и суммы); 409 `IDEMPOTENCY_KEY_REUSED`; 422 `INVALID_AMOUNT_PRECISION`; 400 `INVALID_IDEMPOTENCY_KEY`, `VALIDATION_FAILED`; 403; 404 |
| `GET /accounts/{id}/transactions?page&size` | история (только владелец), новые сверху | 200 `PageResponse` (`size` 1..100, по умолчанию 20; `sort` клиента игнорируется); 403; 404 |
| `POST /internal/transfers` `{transferId, initiatorId, fromAccountId, toAccountId, amount, currency}` + `X-Internal-Token` | атомарный перевод | 201 (выполнено), 200 (повтор того же `transferId`), тело с `fromOwnerId`/`toOwnerId`; 409 `TRANSFER_CONFLICT`; 403 `FORBIDDEN` (счёт списания не принадлежит `initiatorId`); 422 `INSUFFICIENT_FUNDS`, `CURRENCY_MISMATCH`, `SAME_ACCOUNT`, `INVALID_AMOUNT_PRECISION`; 404; 401 `UNAUTHORIZED` |
| `POST /internal/transfers/{transferId}/reversal` `{initiatorId}` + `X-Internal-Token` | атомарный возврат перевода (журнал `REVERSAL`) | 201 (выполнен), 200 (повтор); 403; 404 `TRANSFER_NOT_FOUND`; 409 `REVERSAL_INSUFFICIENT_FUNDS`, `REVERSAL_WINDOW_EXPIRED` |

Сумма: больше 0, до 15 цифр в целой части и до 4 в дробной (лишние знаки отклоняются, не округляются). Кроме того, при пополнении и переводе значащих знаков после запятой не больше `minor_units` валюты (у RUB, USD, EUR два), иначе 422; повтор уже выполненной операции возвращает сохранённый результат (решение 66). Любая операция может вернуть 503 (см. ключевое решение 11 выше).

### transfer-service: API и поведение (реализовано)

| Метод и путь | Назначение | Ответы |
|---|---|---|
| `POST /transfers` `{fromAccountId, toAccountId, amount, currency}` + `Idempotency-Key` (обязателен, ≤100 символов) | создать перевод; инициатор = `sub` | 201 (создан и обработан: `COMPLETED` или `FAILED` с `failureReason`), 200 (повтор того же ключа и параметров), 202 (`PENDING`, account-service недоступен), 409 `IDEMPOTENCY_KEY_REUSED`, 422 `SAME_ACCOUNT`, 400 `INVALID_IDEMPOTENCY_KEY` / `VALIDATION_FAILED`, 502 `UPSTREAM_ERROR`, 401 |
| `GET /transfers/{id}` | перевод (только инициатору) | 200; 404 `TRANSFER_NOT_FOUND` (проверяется первым); 403 `FORBIDDEN` (чужой, ADMIN обхода не даёт); 401 |
| `GET /transfers?direction=outgoing\|incoming\|all&status&from&to&page&size` | список переводов пользователя (решение 120); `direction` по умолчанию `all`; входящие только `COMPLETED` и `REVERSED`, у получателя `fee` и `failureReason` равны null; в элементе есть поле `direction` | 200 `PageResponse`; 400 `INVALID_LIST_PARAMETER`; 401 |
| `POST /transfers/{id}/reversal` | вернуть свой перевод целиком, один раз (инициатор = `sub`, окно `app.reversal.window`) | 201 (возвращён, `REVERSED`), 200 (повтор); 403 `FORBIDDEN`; 404 `TRANSFER_NOT_FOUND`; 409 `TRANSFER_NOT_REVERSIBLE`, `REVERSAL_INSUFFICIENT_FUNDS`, `REVERSAL_WINDOW_EXPIRED`; 502; 503 |

Тело ответа: `{id, fromAccountId, toAccountId, amount, fee, currency, status, failureReason, createdAt, updatedAt, reversedAt}`; `id` = `transferId` для account-service. Сумма как в account-service (>0, до 15+4 знаков), валюта `^[A-Z]{3}$`.

Исходы вызова account-service (решения 32–33 в `docs/decisions.md`): 201/200 → `COMPLETED`; 404/403/422 → `FAILED` с кодом в `failure_reason`; 503/5xx/сеть/таймаут (после 3 попыток с тем же `transferId`, таймауты 2 с / 8 с) → остаётся `PENDING`, клиенту 202; 401/400/409/неизвестный 4xx → остаётся `PENDING`, клиенту 502, статус `FAILED` не ставится. Повтор запроса для `PENDING` заново вызывает account-service с тем же `transferId`. Параллельные запросы одного ключа внутри экземпляра дают один вызов (`KeyedLock`); между экземплярами дубль безвреден.

Фоновое добивание (`PendingTransferRetrier`, `PendingRetryScheduling`; решения 35, 64): `app.pending-retry.enabled` (env `PENDING_RETRY_ENABLED`, по умолчанию `true`), `interval: 30s`, `min-age: 60s`, `batch-size: 50`, `max-attempts: 20`, `max-age: 24h`; выбор партии `FOR UPDATE SKIP LOCKED` в короткой транзакции по давности последней попытки, обработка вне транзакции; при недоступности account-service проход прекращается. Попытка, после которой перевод остался `PENDING`, пишется в `retry_attempts` и `last_attempt_at`. Достигший предела остаётся `PENDING` (не `FAILED`), один раз пишется ERROR (`retry_exhausted_at`), метрика `transfer.pending.stuck`; повторный `POST` клиента работает. В общем тестовом контексте планировщик выключен, логика проверяется вызовом `runOnce()`.

### transfer-service: outbox и публикация в Kafka (реализовано)

- Запись: `TransferProcessor.finalizeTransfer` вызывает `OutboxWriter` (`Propagation.MANDATORY`) только при `applied == true`: `writeTransferCompleted(transfer, toOwnerId, now)` (владелец получателя из ответа account-service) или `writeTransferFailed(transfer, now)`. Конструктор процессора: `(TransferRepository, AccountServiceClient, OutboxWriter, PlatformTransactionManager, Clock)`. `OutboxEvent` (`Persistable`, `payload` JSONB строкой), `OutboxRepository.lockUnpublished(limit)` (native, `SKIP LOCKED`, `MANDATORY`).
- Публикация: `OutboxPublisher.runOnce()` возвращает `Report(selected, published, stoppedEarly, parked)`; одна транзакция: выборка неотправленных и незапаркованных, отправка по порядку с ожиданием `send-timeout`, `markPublished`; при первой ошибке остановка. Ошибки из-за самого события (`SendFailures`) считаются в `attempts`, после `max-attempts` событие паркуется (`parked_at`, счётчик `outbox.parked`, ERROR) и проход идёт дальше (решение 61). `OutboxScheduling` (флаг `app.outbox.enabled`, пауза от конца прохода), `OutboxTopicConfig` (`NewTopic` `transfers.events.v1`, 3 партиции, 1 реплика, только при включённой публикации), `OutboxProperties` (`enabled` / `OUTBOX_ENABLED` = `true`, `interval` 1s, `batch-size` 100, не больше 1000, `send-timeout` 5s, `max-attempts` 10) и `OutboxConfig`.
- Очистка (решение 62): `OutboxCleaner.runOnce()` и `OutboxCleanupScheduling`, `app.outbox.cleanup.*` (`enabled` `true`, `interval` 1h, `retention` 7d, `batch-size` 1000); удаляются только отправленные раньше срока, счётчик `outbox.cleaned`.
- Продюсер: `spring.kafka.producer.*` в `application.yml` (`acks=all`, идемпотентность, `linger.ms=5`, `request.timeout.ms=3000`, `delivery.timeout.ms=5000`, `max.block.ms=3000`).
- Сообщение: ключ = `aggregate_id`, значение = JSON события, заголовки `event-type` и `event-id`.

### notification-service: повторы и внутреннее API (реализовано)

- Публичное API (решение 119): `GET /notifications?page&size` с `Authorization: Bearer` (проверка открытым ключом, нужен `JWT_PUBLIC_KEY_PATH`); ответ `PageResponse` из `{id, type, message, createdAt}`, новые сверху; 401 `UNAUTHORIZED`. Типы: `TRANSFER_COMPLETED`, `TRANSFER_SENT` (отправитель, решение 118), `TRANSFER_FAILED`, `TRANSFER_REVERSED`. Фильтры безопасности два: `/internal/**` с токеном сервиса и остальное с JWT.

- Потребитель: `app.consumer.retry` (`attempts` 10, `initial-interval` 1s, `multiplier` 2, `max-interval` 30s); `DltObserver` считает `notification.consumer.dlt{reason=parse|exhausted}` и пишет ERROR без тела сообщения.
- Отправка: статусы `NEW → SENDING → SENT | NEW (повтор) | FAILED`; `app.dispatch.lease` 2m, `app.dispatch.retry` (`max-attempts` 5, `initial-backoff` 10s, `multiplier` 2, `max-backoff` 10m); `runOnce()` → `Report(sent, failed, reclaimed, retried)`; счётчик `notification.dispatch.result{status=sent|failed}`.
- API с заголовком `X-Internal-Token` (иначе 401 `UNAUTHORIZED`):

| Метод и путь | Назначение | Ответы |
|---|---|---|
| `POST /internal/notifications/{id}/retry` | вернуть `FAILED` в очередь | 200 `{id, status}`; 404 `NOTIFICATION_NOT_FOUND`; 409 `NOTIFICATION_NOT_FAILED` |
| `POST /internal/notifications/retry-failed?limit=100` | вернуть до `limit` (1..1000) самых старых `FAILED` | 200 `{requeued}`; 400 `INVALID_LIMIT` |

### payment-assistant: API и поведение (реализовано)

- **Диагностика в ядре** (токен `X-Diagnostics-Token`, `DIAGNOSTICS_API_TOKEN`, по умолчанию `diagnostics_dev_token`; только GET; пустой или равный `INTERNAL_API_TOKEN` останавливает старт): `GET /internal/diagnostics/transfers/{id}` (transfer-service), `GET /internal/diagnostics/transfers/{transferId}/ledger` (account-service), `GET /internal/diagnostics/notifications?sourceEventId=` (notification-service). Токен ничего другого не открывает, `INTERNAL_API_TOKEN` не открывает диагностику. В ответах нет ключей идемпотентности, id пользователей, payload события, текста уведомления и остатков.
- **Ассистент** (порт 8084, только `127.0.0.1`, проверка `Origin`): `POST /diagnoses {transferId}` → `{code, explanation, evidence[{source, id, field, value}]}`; 404 `TRANSFER_NOT_FOUND`, 503 `MODEL_UNAVAILABLE`, 504 `DIAGNOSIS_TIMEOUT`; MCP на `/mcp` с инструментами `get_transfer_diagnostics`, `get_ledger_entries`, `get_notifications`. Метрики `assistant.diagnosis.duration` (тег `outcome`) и `assistant.diagnosis.tool.calls` на `/actuator/metrics`.
- **Разбор.** Java получает перевод (404 и недоступность без модели), модель получает его в промпте и запрашивает журналы и уведомление инструментами, ограниченными этим переводом (не больше 6 вызовов за попытку, общий таймаут 180 с). `AnswerVerifier` сверяет доказательства с данными запуска, код со статусом и таблицей; при замечаниях одна повторная попытка, затем `UNVERIFIED`. Таблица кодов (14, первый подходящий сверху) и пределы: `payment-assistant/README.md`. Коды можно вычислить правилами; таблица служит эталоном для оценки агента.
- **Evals.** 19 случаев в `src/test/resources/eval/` (16–19 отложенные), тест с тегом `eval` вне `mvn verify`: `mvn -f payment-assistant/pom.xml test -Peval`; промпты `prompts/diagnose-v1.st` и `diagnose-v2.st`, выбор `DIAGNOSIS_PROMPT_VERSION` (по умолчанию `v2`). Результаты v1 и v2: README ассистента.

### OpenAPI и Swagger UI (реализовано)

- account-service и transfer-service: `/swagger-ui.html`, `/v3/api-docs` (и `.yaml`), без токена. У notification-service есть публичный `GET /notifications` (решение 119), Swagger для него не подключён.
- `config/OpenApiConfig`: заголовок и схема `bearerAuth`. Требование токена (`@SecurityRequirement`) и ответы с ошибками (`@ApiResponse` со схемой `ApiError`) указаны на контроллерах.
- Новый эндпоинт или код ошибки описывается там же. Если у метода есть `@ApiResponse` для ошибки, успешный ответ тоже нужно объявить явно, иначе он пропадёт из описания; ответ с ошибкой без `content` получил бы схему успешного ответа.
- `application.yml`, блок `springdoc`: `/internal/**` исключён, `override-with-generic-response: false`, выключатель `API_DOCS_ENABLED` (по умолчанию `true`).
- Тесты: `config/OpenApiTest` (состав описания, доступ без токена), `config/ApiDocsSwitchTest` (выключатель, без Spring-контекста).

### Веб-клиент `web/` (реализовано)

Экраны: вход и регистрация; главная (счета, последние 5 переводов); `/accounts/new`; `/deposit`; `/transfer` (поиск получателя, отправка, статус); `/history` (переводы и операции счёта); `/history/transfers/:id` (детали, возврат); `/notifications`; на телефоне `/more` и `/profile`. Тексты интерфейса русские, ошибки выбираются по `code`, текст сервера не показывается.

- Адреса API относительные, их проксирует Vite (`web/vite/proxy.ts`); запрос с `Accept: text/html` получает приложение, поэтому запросы данных шлют `Accept: application/json` (решение 126).
- Сессия: `web/src/auth/`; запросы и деньги: `web/src/api/` (решения 127, 128).
- Правки DTO на бэкенде требуют обновить схемы `web/openapi/*.json` и `npm run api:generate` (типы уведомлений: `src/api/notifications.ts`, вручную).

## 5. Структура БД

Миграции account-service V1–V4 применялись на PostgreSQL 16 с проверкой ограничений; V5–V7, как и все миграции проверяются интеграционными тестами на `postgres:17`.

**account_db** (V1–V7; V7: `refresh_tokens`):
- `currencies(code PK, name, minor_units)` — сидированы RUB, USD, EUR.
- `users(id UUID PK, email, password_hash, roles TEXT[], created_at, updated_at)`; уникальный индекс по `lower(email)`.
- `accounts(id, owner_id → users, currency → currencies, balance NUMERIC(19,4) CHECK >= 0, version, created_at, updated_at)`; индекс по `owner_id`. Статусов у счёта нет. Ограничения «один счёт на валюту» нет.
- `account_transactions(id, account_id → accounts, type IN (DEPOSIT, TRANSFER_DEBIT, TRANSFER_CREDIT), amount CHECK > 0, balance_after CHECK >= 0, transfer_id NULL, idempotency_key VARCHAR(100) NULL, created_at)`; `UNIQUE (transfer_id, type)`; CHECK: для переводов `transfer_id` обязателен, для пополнений должен быть NULL; **V3:** частичный уникальный индекс `uq_acc_tx_account_idem (account_id, idempotency_key) WHERE idempotency_key IS NOT NULL`, CHECK `idempotency_key` только у `DEPOSIT` и не пустой (у пополнений до V3 ключа нет); индекс `(account_id, created_at DESC, id DESC)`.
- `audit_log(id identity, actor_id NULL, action, entity_type, entity_id, details JSONB, created_at)`; индексы по сущности и актору. Действия: `CREATE_ACCOUNT`, `DEPOSIT`, `TRANSFER`, а также регистрация и вход; `actor_id` — пользователь (для перевода `initiatorId`), NULL только у системных действий.
- **V4 (ledger):** `accounts` получил `UNIQUE (id, currency)`. `ledger_journals(id, kind IN (DEPOSIT, TRANSFER), transfer_id NULL UNIQUE, created_at)`; `ledger_entries(id, journal_id, account_id NULL, system_account NULL, account_transaction_id NULL UNIQUE, currency, direction IN (DEBIT, CREDIT), amount CHECK > 0, created_at)`: ровно одно из `account_id`/`system_account` (сейчас только `EXTERNAL_FUNDING`, строки в `accounts` у него нет), составной внешний ключ `(account_id, currency)`. Баланс клиента = Σ CREDIT − Σ DEBIT. Отложенные `CONSTRAINT TRIGGER` проверяют при commit баланс журнала по валютам. Существующие проводки перенесены в журналы той же миграцией; неполный перевод останавливает миграцию.
- Триггеры `forbid_modification` на `account_transactions`, `audit_log`, `ledger_journals` и `ledger_entries`.
- **V5 (комиссия):** системный счёт `FEES` и запись комиссии в журнале перевода; проверка баланса журнала учитывает её.
- **V6 (возврат):** `ledger_journals.kind` включает `REVERSAL`, колонка `reverses_journal_id` (уникальна, обязательна только у `REVERSAL`); `account_transactions.type` включает `REVERSAL_DEBIT` (получатель, `amount`) и `REVERSAL_CREDIT` (отправитель, `amount + fee`); триггерная функция проверяет, что записи `REVERSAL` точно обратны записям исходного журнала.
- **V7 (refresh-токены):** `refresh_tokens(id, token_hash UNIQUE (64 hex, SHA-256), family_id, user_id → users, previous_id, created_at, expires_at, family_expires_at, used_at, revoked_at)`; CHECK `expires_at <= family_expires_at`; сам токен в базе не хранится. Повторное использование пишет в `audit_log` действие `REFRESH_TOKEN_REUSE`.

**transfer_db** (V1–V6; V4: колонка `fee`; V5: статус `REVERSED`, `reversed_at`, `chk_transfers_reversed`; V6: `to_owner_id` с CHECK и частичным индексом):
- `transfers(id UUID PK = transfer_id, idempotency_key, initiator_id, from_account_id, to_account_id, amount CHECK > 0, currency, status IN (PENDING, COMPLETED, FAILED), failure_reason, created_at, updated_at)`; `UNIQUE (initiator_id, idempotency_key)`; CHECK `from <> to`; индексы по счетам/инициатору и частичный по `status = 'PENDING'`. **V3:** `retry_attempts` (по умолчанию 0, CHECK >= 0), `last_attempt_at`, `retry_exhausted_at`; частичный индекс по `PENDING` теперь `(COALESCE(last_attempt_at, created_at), id)`.
- `outbox_events(id UUID PK = event_id, aggregate_id, type, payload JSONB, created_at, published_at)`; частичный индекс по неотправленным. **V2:** `attempts` (по умолчанию 0, CHECK >= 0), `last_error`, `parked_at`; индекс по неотправленным и незапаркованным `(created_at, id)`.

**notification_db** (V1–V4; V3: тип `TRANSFER_REVERSED`; V4: тип `TRANSFER_SENT`, `UNIQUE (source_event_id, user_id)` вместо `UNIQUE (source_event_id)`):
- `notifications(id, user_id, type IN (TRANSFER_COMPLETED, TRANSFER_FAILED), message, source_event_id UNIQUE, status IN (NEW, SENT, FAILED), created_at, sent_at)`; индекс `(user_id, created_at DESC)`. **V2:** статус `SENDING`, `attempts` (CHECK >= 0), `next_attempt_at`, `last_error VARCHAR(500)`, `sending_until` (заполнен ровно у `SENDING`); вместо индекса по `NEW` частичный `(created_at, id)` по `NEW` и `SENDING`.
- `processed_events(event_id PK, processed_at)` — опциональный inbox (уникальность по `source_event_id` уже защищает от дублей).

Схемы баз, роли и права создаёт `docker/postgres-init/00_init_databases.sh` (выполняется один раз при первом создании тома Postgres).

## 6. Структура репозитория

```
transfers-springboot/
├── pom.xml                         # родительский, Boot 3.5.16, модули
├── Dockerfile                      # один на все сервисы, ARG MODULE
├── docker-compose.yml              # инфраструктура + сервисы (профиль apps) + Prometheus и Grafana (профиль monitoring), k6 (профиль load)
├── .env.example  .gitignore  .dockerignore  .gitattributes
├── AGENTS.md  AI_CONTEXT.md  README.md  docs/decisions.md
├── .github/workflows/ci.yml        # mvn -B verify; проверки web/; проверка Compose, promtool check config и test rules, k6 inspect
├── .github/workflows/e2e.yml       # сквозные тесты web/ против Compose, только вручную
├── web/                            # веб-клиент: src/ (api, auth, accounts, history, transfer, pages, layout, theme, pwa, lib), vite/, openapi/, e2e/, public/
├── docker/postgres-init/00_init_databases.sh
├── docker/monitoring/prometheus/   # prometheus.yml, alerts.yml, alerts.test.yml
├── docker/monitoring/grafana/      # provisioning (источник, провайдер дашбордов), dashboards/transfers.json
├── load/                           # k6: пять сценариев и lib/ (параметры, подготовка, операции, итог)
├── docs/load-testing.md            # порядок замеров и результаты
├── scripts/gen-keys.sh, scripts/load-window.sh
├── events-contract/                # Topics, EventTypes, TransferCompletedEvent, TransferFailedEvent, TransferReversedEvent; тестовые ресурсы `contract/` с эталонными JSON событий
├── account-service/                # см. ниже
├── transfer-service/               # io.moneyflow.transfer: common, config, client, transfer, outbox, ratelimit; db/migration V1–V6
├── notification-service/           # io.moneyflow.notification: common, config (внутренний токен, JWT), notification, consumer, dispatch, diagnostics; db/migration V1–V4
└── payment-assistant/              # вне <modules>, Boot 4.2: io.moneyflow.assistant: client, tools, mcp, web, diagnosis; prompts/, README.md
```

Пакеты по фичам. **account-service** (`io.moneyflow.account.*`):
- `auth` — `User`, `UserRepository`, `AuthController`, `AuthService`, `JwtTokenService`, refresh-токены (`RefreshToken`, `RefreshTokenRepository`, `RefreshTokenService`, `RefreshTokenProperties`, `RefreshCookies`, `RefreshCookieProperties`, `RefreshTokenCleaner` и его планировщик `RefreshTokenCleanupScheduling`/`RefreshTokenCleanupProperties`, `AuthSession`, `InvalidRefreshTokenException`), `AuthRateLimits`, `CurrentUser`, DTO (`RegisterRequest`, `LoginRequest`, `AuthResponse`, `IssuedToken`), исключения;
- `ratelimit` — `RateLimiter` (Lua на Redis, fail-open), `RateLimitProperties`, `RateLimitConfig`, `RateLimitExceededException` (429 `RATE_LIMITED`).
- `account` — `Account`, поиск получателя (`RecipientLookupController`, `RecipientLookupService`, `RecipientLookupResponse`, `RecipientNotFoundException`, `InvalidLookupParameterException`),, `AccountService`, `AccountController`, `Currency`, DTO (`CreateAccountRequest{currency}`, `DepositRequest`, `AccountResponse`, `BalanceResponse`, `DepositResult`), исключения;
- `transaction` — `AccountTransaction` (`@Immutable`, создаётся фабриками), `TransactionType`, репозиторий, `TransactionService`, `TransactionController`, `TransactionResponse`;
- `transfer` — `TransferService`, `InternalTransferController`, DTO и исключения внутреннего перевода; возврат: `TransferReversalService`, `InternalReversalController`, `ReversalOutcome`, `ReversalProperties`, `ReversalConfig`; комиссия: `fee` (`FeeProperties`, `FeeConfig`, `TransferFeeCalculator`);
- `ledger` — `LedgerJournal`, `LedgerEntry` и их репозитории, `LedgerService` (`Propagation.MANDATORY`), `LedgerReconciliation`, `LedgerReconciliationScheduling` (`app.ledger.reconciliation.*`);
- `cache` — `BalanceCache`, `BalanceCacheConfig`, `BalanceCacheProperties` (`app.balance-cache.*`), `BalanceQueryService`;
- `audit` — `AuditLog`, `AuditService` (`Propagation.MANDATORY`), `AuditActions`;
- `common` — `ApiError`, `ApiException`, `GlobalExceptionHandler`, `PageResponse`;
- `config` — `SecurityConfig` (публичное API, `@Order(2)`), `InternalSecurityConfig` (`/internal/**`, `@Order(1)`), `InternalApiTokenFilter`, `InternalApiProperties`, `ApiErrorSecurityHandler`, `JwtProperties`, `JwtKeyPair`, `JwtKeyLoader`, `JwtConfig`, `PasswordEncoderConfig`.

**transfer-service** (`io.moneyflow.transfer.*`):
- `common` — `ApiError`, `ApiException`, `GlobalExceptionHandler`, `CurrentUser` (UUID из `sub`), `UnauthorizedException`;
- `config` — `SecurityConfig`, `ApiErrorSecurityHandler`, `JwtProperties`, `JwtPublicKeyLoader`, `JwtKeyException`, `JwtConfig` (файловые бины `@Lazy`), `ClockConfig`;
- `client` — `AccountClientProperties`, `AccountClientConfig` (`RestClient`), `AccountServiceClient`, `AccountCallResult` (sealed: `Completed`/`Rejected`/`Unavailable`/`UpstreamError`), `InternalTransferRequest`/`InternalTransferResult` (дубли DTO account-service);
- `transfer` — `Transfer` (`Persistable`), `TransferStatus`, `TransferRepository` (`findByIdForUpdate`, `lockStalePending`), `TransferProcessor` (транзакции через `TransactionTemplate`), `KeyedLock`, `ProcessingResult`, `TransferService`, `TransferController`, DTO (`CreateTransferRequest`, `TransferResponse`, `CreateTransferResult`), исключения (`*Exception`), `PendingRetryProperties`, `PendingRetryConfig`, `PendingTransferRetrier`, `PendingRetryScheduling`;
- `ratelimit` — те же четыре класса, что в account-service (правило `transfer`, субъект — пользователь).
- `outbox` — `OutboxEvent`, `OutboxRepository`, `OutboxWriter`, `OutboxPublisher`, `OutboxScheduling`, `OutboxTopicConfig`, `OutboxProperties`, `OutboxConfig`, `SendFailures`, `OutboxCleaner`, `OutboxCleanupScheduling`, `OutboxCleanupProperties`.

**notification-service** (`io.moneyflow.notification.*`):
- `common` — `ApiError`, `PageResponse`;
- `config` — `ClockConfig`, `InternalApiConfig`, `InternalApiProperties`, `InternalApiTokenFilter`, `SecurityConfig` (две цепочки: `/internal/**` и JWT), `JwtConfig`, `JwtProperties`, `JwtPublicKeyLoader`, `JwtKeyException`, `ApiErrorSecurityHandler`;
- `notification` — `Notification` (`Persistable`, без `@ManyToOne`), `NotificationType`, `NotificationStatus`, `NotificationRepository` (`insertIfAbsent` — нативный `ON CONFLICT DO NOTHING`, `lockDispatchable`, `lockById`, `lockFailed` — `FOR UPDATE`, все `Propagation.MANDATORY`), `NotificationMessages` (тексты), `NotificationService` (`handle(...)` → `Outcome {CREATED, DUPLICATE, NO_RECIPIENT}`), `NotificationRetryService`, `InternalNotificationController`, `NotificationController` (`GET /notifications`), `NotificationResponse`, исключения ручного повтора;
- `consumer` — `TransferEventsListener` (`@KafkaListener`, `autoStartup` от `app.consumer.enabled`), `TransferEventParser`, `ParsedEvent`, `EventParseException`, `ErrorClassification`, `ConsumerErrorHandlingConfig` (`DefaultErrorHandler`, `DeadLetterPublishingRecoverer`), `ConsumerTopicConfig` (`NewTopic` для DLT), `ConsumerProperties`, `ConsumerPropertiesConfig`, `DltObserver`;
- `dispatch` — `NotificationChannel`, `LoggingNotificationChannel`, `NotificationDispatcher` (`runOnce()` → `Report(sent, failed, reclaimed, retried)`), `DispatchScheduling`, `DispatchProperties`, `DispatchPropertiesConfig`.

**payment-assistant** (`io.moneyflow.assistant.*`):
- `client` — три клиента диагностики (`TransferDiagnosticsClient`, `LedgerDiagnosticsClient`, `NotificationDiagnosticsClient`), их `record`-ответы, `DiagnosticsHttp`, `DiagnosticsException` (404, 401 и недоступность различаются), `ServicesProperties`, `DiagnosticsProperties`;
- `tools` — `DiagnosticsTools`, `ToolSpecs` (имена и описания), `ToolException`, `EventNotifications`; `mcp` — `DiagnosticsMcpTools` (`@McpTool`);
- `web` — `DiagnosisController`, `LocalOriginFilter`;
- `diagnosis` — `DiagnosisService` (workflow), `DiagnosisCode`, `Diagnosis`, `Evidence`, `Source`, `DiagnosisRun` (что запрошено и получено), `RunTools` и `RunToolsFactory` (инструменты на запуск), `AnswerVerifier`, `ResponseFormat`, `DiagnosisProperties`, `DiagnosisConfig`, `DiagnosisMetrics`, `DiagnosisException`.
Тесты: модель подменена `ChatModel` со сценарием, Ollama и Docker не нужны; eval-пакет и фикстуры `eval/NN` описаны в README ассистента.

**Тесты** (список классов — `Glob` по `src/test`; здесь правила и базовые классы):

- Классы названы `*Test`, а не `*IT`: CI запускает `mvn verify` без Failsafe, `*IT` не выполнились бы. Быстрые тесты не поднимают контекст; интеграционные идут на Testcontainers.
- **account-service:** `support/IntegrationTestBase` (`@Import` `PostgresTestConfig` + `JwtTestConfig`; один контейнер Postgres и один кэшированный контекст на прогон; помощники `bearer`, `expiredBearer`, `ownerBearer`, `ownerOf`). `LockTimeoutTest` — свой контекст с `lock_timeout = 500ms` и отдельный контейнер. Проводки и аудит не очищаются (триггеры), тесты создают уникальные данные.
- **transfer-service:** `support/` — `IntegrationTestBase` (`account-service.retry-backoff=0ms`, добивание `PENDING` и публикация outbox выключены: `app.outbox.enabled=false`), `PostgresTestConfig`, `JwtTestConfig`, `TestTokens`, `AccountMock` на `MockRestServiceServer` с `@Primary` `RestClient`, `AccountMockTestConfig`. Ожидания `MockRestServiceServer` регистрируются до первого запроса. Ожидаемые `ERROR` в логах тестов, провоцирующих ошибки, не подавляются. Планировщики в тестах не работают, проходы вызываются из теста (`runOnce()`). `KafkaIntegrationTestBase` + `KafkaTestConfig` дают единственный дополнительный контекст (свой Postgres и Kafka, планировщик с интервалом в час); настоящий брокер только в `OutboxKafkaIntegrationTest`, в `OutboxPublisherIntegrationTest` (общий контекст) `KafkaTemplate` подменён Mockito. Тесты `outbox_events` чистят таблицу перед собой или ищут свои события по `aggregate_id`.
- **notification-service:** `support/` — `IntegrationTestBase` (потребитель и dispatcher выключены), `PostgresTestConfig`, `KafkaIntegrationTestBase` и `KafkaTestConfig` (`apache/kafka:4.1.2`, шпионы `@MockitoSpyBean`), `TestEvents`; на брокере — `TransferEventsKafkaIntegrationTest`.

## 7. Конфигурация и запуск

- `application.yml` каждого сервиса (в `src/main/resources/`) читает значения из переменных окружения со значениями по умолчанию для локальной разработки (остаются по решению автора):
  `SERVER_PORT`, `SPRING_DATASOURCE_URL/USERNAME/PASSWORD`, `SPRING_KAFKA_BOOTSTRAP_SERVERS`; **`INTERNAL_API_TOKEN`** (по умолчанию `internal_dev_token`; пустое значение останавливает старт) нужен account-service и notification-service (проверяют) и transfer-service (отправляет), значение должно совпадать; notification-service не подключает `.env`, при запуске из IDE ему нужна переменная окружения. transfer-service дополнительно: `ACCOUNT_SERVICE_URL` (по умолчанию `http://localhost:8081`, в Compose `http://account-service:8080`), `PENDING_RETRY_ENABLED` (по умолчанию `true`), `OUTBOX_ENABLED` (по умолчанию `true`); `SPRING_DATA_REDIS_*` ему не нужны. notification-service дополнительно: `CONSUMER_ENABLED` и `DISPATCH_ENABLED` (по умолчанию `true`; остальные параметры `app.consumer.*` и `app.dispatch.*` только в `application.yml`). Параметры доработок в `application.yml` (проверяются при старте): `app.consumer.retry.*`, `app.dispatch.lease`, `app.dispatch.retry.*`, `app.internal.api-token`; `app.pending-retry.max-attempts` / `max-age`, `app.outbox.max-attempts`, `app.outbox.cleanup.*`, `account-service.read-timeout` (8s). В Compose и `.env.example` переменные есть.
  **`JWT_PRIVATE_KEY_PATH`, `JWT_PUBLIC_KEY_PATH`** — абсолютные пути к PEM-ключам, значений по умолчанию нет (старт без них падает); account-service нужны оба, transfer-service и notification-service только `JWT_PUBLIC_KEY_PATH`. Для IDE/Maven лежат в `.env` (прямые слэши); `application.yml` подключает `.env` через `spring.config.import: optional:file:.env[.properties]` (и `../.env`). В Docker пути фиксированы в `docker-compose.yml` (`/keys/...`), хостовые из `.env` в контейнер не попадают.
- account-service, refresh-токены (решение 116): `REFRESH_TOKEN_TTL` (7d), `REFRESH_TOKEN_MAX_LIFETIME` (30d), `REFRESH_TOKEN_CLEANUP_ENABLED` (true), `REFRESH_TOKEN_COOKIE_SECURE` (false локально; для HTTPS true).
- Ограничение частоты (решение 117): `RATE_LIMIT_ENABLED` (true; нагрузочные прогоны k6 создают сотни пользователей с одного адреса, их запускают с `false`), `RATE_LIMIT_<ПРАВИЛО>_LIMIT` и `RATE_LIMIT_<ПРАВИЛО>_WINDOW` для `LOGIN`, `REGISTER`, `REFRESH`, `LOOKUP` (account-service) и `TRANSFER` (transfer-service; нужны `REDIS_HOST`, `REDIS_PORT` при запуске из IDE).
- account-service: `TRANSFER_FEE_PERCENT` (0, комиссия выключена; Compose передаёт её в контейнер), `REVERSAL_WINDOW` (24h); минимум комиссии по валютам — `app.fees.transfer.minimum` в `application.yml` (решения 100, 102, 107).
- payment-assistant: `DIAGNOSTICS_API_TOKEN` (по умолчанию `diagnostics_dev_token`; один на account-, transfer- и notification-service, они передают его в контейнеры строками `docker-compose.yml`), `TRANSFER_SERVICE_URL`, `ACCOUNT_SERVICE_URL`, `NOTIFICATION_SERVICE_URL`, `OLLAMA_BASE_URL`, `OLLAMA_MODEL`, `DIAGNOSIS_TIMEOUT` (180s), `DIAGNOSIS_PROMPT_VERSION` (v2). Запуск: `mvn -f payment-assistant/pom.xml spring-boot:run`, ядро и Ollama должны работать. Для 100 % GPU на 8 ГБ Ollama нужны `OLLAMA_FLASH_ATTENTION=1` и `OLLAMA_KV_CACHE_TYPE=q8_0`; контекст модели 8192 (решение 113).
- Пароли по умолчанию: `account_dev_password`, `transfer_dev_password`, `notification_dev_password`; админ Postgres `postgres_dev_password`. Переопределяются через `.env` (`ACCOUNT_DB_PASSWORD` и т. д.). Реальные секреты не коммитить.
- Хостовые порты инфраструктуры: **Postgres 5433** (`POSTGRES_HOST_PORT`, чтобы не конфликтовать с локальным PostgreSQL на 5432), Kafka для IDE `localhost:29092`, внутри сети Docker `kafka:9092`, Redis 6379 (кэш баланса и счётчики ограничения частоты).
- Запуск:
  ```bash
  docker compose up -d                              # postgres, redis, kafka
  mvn verify                                        # нужен запущенный Docker (Testcontainers)
  mvn -pl account-service -am clean verify          # только account-service
  mvn -pl account-service spring-boot:run           # запуск из Maven (порт 8081)
  docker compose --profile apps up -d --build       # + три сервиса
  curl localhost:8081/actuator/health               # и 8082, 8083
  ```
  Сервисы можно запускать из IDE (порты 8081/8082/8083 по умолчанию), инфраструктуру — через Compose.
- Лимиты памяти в Compose: сервисы по 512 МБ, Postgres 384 МБ, Kafka 768 МБ (куча 384 МБ), Redis 160 МБ, Prometheus 256 МБ, Grafana 512 МБ (`GRAFANA_MEM_LIMIT`), k6 1 ГБ.
- Мониторинг (решения 71–74): `docker compose --profile apps --profile monitoring up -d --build`, Prometheus `prom/prometheus:v3.13.5` на `127.0.0.1:9090`, срок хранения задан в `prometheus.yml` (флаг `--storage.tsdb.retention.time` в этой версии устаревший). Собираются только сервисы в контейнерах. Во всех трёх `application.yml` включены гистограммы `http.server.requests`; свои метрики transfer-service: `outbox.pending`, `outbox.parked`, `outbox.cleaned`, `transfer.pending.stuck`.
- Grafana `grafana/grafana:13.3.1` на `127.0.0.1:3000` (решения 75–76): `admin` / `GRAFANA_ADMIN_PASSWORD` (по умолчанию `grafana_dev_password`), всё из файлов, тома нет, предустановка плагинов выключена. Дашборд `transfers-overview`, источник с uid `prometheus`.
- Нагрузочный тест (решение 78): `docker compose run --rm k6 run [-o experimental-prometheus-rw] <сценарий>.js`, образ `grafana/k6:2.4.0`, параметры `USERS`, `VUS`, `DURATION`, `HISTORY_DEPOSITS`, `SETUP_BATCH`; Prometheus принимает remote write.
- account-service: `ACCOUNT_DB_POOL_SIZE` (10), `ACCOUNT_DB_LOCK_TIMEOUT` (`5s`) (решение 79).
- Скрипты инициализации Postgres выполняются только на пустом томе: после смены паролей — `docker compose down -v`.
- Windows: `.sh`-файлы должны иметь окончания строк LF (защищает `.gitattributes`); в PowerShell `curl` — псевдоним, использовать `curl.exe` или `.http`-файл IDEA.

### Веб-клиент

В каталоге `web/`, стенд запущен отдельно (`docker compose --profile apps up -d --build`):

```bash
npm ci
npm run dev                              # http://localhost:5173
npm run lint && npm run typecheck && npm test && npm run build
npm run preview                          # собранное приложение, 4173; только здесь работает service worker
npx playwright install chromium          # один раз
npm run e2e                              # сам собирает и поднимает preview на 4175
```

- E2E нужен стенд без лимитов: `RATE_LIMIT_ENABLED=false docker compose --profile apps up -d --build`; каждый прогон создаёт новых пользователей `e2e-…@example.test`. Отчёт: `npx playwright show-report`.
- Необязательные переменные в `web/.env.local` (образец `web/.env.example`): `DEV_PROXY_*_URL` (адреса сервисов), `DEV_HTTPS_CERT` и `DEV_HTTPS_KEY` (пути к сертификату).
- Проверка с телефона: `mkcert -install`; в `web/` `mkdir -p certs` и `mkcert -cert-file certs/lan.pem -key-file certs/lan-key.pem <IP компьютера> localhost 127.0.0.1`; заполнить обе переменные; `npm run build && npm run preview`. На телефон ставится только `rootCA.pem` (папка из `mkcert -CAROOT`), на iPhone ещё включить доверие сертификату. `rootCA-key.pem` никому не передавать.

### Грабли при локальной работе

- **`--profile apps` действует на все сервисы без профиля тоже.** `docker compose --profile apps down` или `stop` затронет и postgres, kafka, redis (при `down` исчезнет и сеть `transfers-springboot_default`; тома остаются). Точечно останавливать приложения — по именам: `docker compose stop account-service transfer-service notification-service` (или `rm -sf` для удаления).
- **Порт хоста 8081 один:** либо сервис из IDE/Maven, либо контейнер. Для одновременной работы запускать IDE-копию с `SERVER_PORT=8091`. Конфликт даёт `ports are not available` в Docker; `SERVER_PORT=8080` в Dockerfile относится только к порту внутри контейнера.
- **`restart: unless-stopped`** поднимает ранее созданные контейнеры (в том числе приложений, профиль не мешает) после перезапуска Docker, и они занимают порты 8081–8083. Для сервисов приложений рекомендовано убрать `restart` или поставить `"no"`.
- Телефон не открывает приложение: в выводе `preview` должны быть `https://` и строка `Network`. `.env.local` в другой папке, в UTF-16 или с именем `.env.local.txt` молча не читается. После смены IP компьютера нужен новый сертификат.
- Приложение на телефоне хранит только интерфейс: без запущенных `preview` и стенда видно «Нет связи с сервером».
- `npm audit` в `web/` показывает 4 moderate в `glob`/`minimatch` внутри `workbox-build` (только сборка, `--omit=dev` чисто, на 2026-12-29); `npm audit fix --force` не запускать.
- Контейнер приложения собран из кода на момент `--build`: после изменений пересобирать.
- **Kafka недоступна при старте transfer-service с включённым outbox:** `KafkaAdmin` может ждать создания топика до 30 с, затем сервис продолжает работу. `OUTBOX_ENABLED=false` убирает это ожидание; события копятся в `outbox_events` и уходят после включения.
- **Нагрузочные прогоны k6 и лимиты.** Сценарии регистрируют сотни пользователей с одного адреса и упираются в лимит регистрации (10 в час, решение 117): сервисы запускать с `RATE_LIMIT_ENABLED=false` (`.env` и пересоздание `account-service` и `transfer-service`). Окно стадии 1 (`scripts/load-window.sh`) настраивает лимиты само.
- **Демо-скрипт и лимит регистрации.** `demo-seed.js` создаёт трёх пользователей за запуск, поэтому четвёртый запуск за час с одного адреса получит 429 `RATE_LIMITED`. Подождать час или задать `RATE_LIMIT_REGISTER_LIMIT` побольше и пересоздать `account-service`.

## 8. Статус

Сделано (причины — `docs/decisions.md`, чек-листы ручной проверки — `README.md`; устройство — разделы 3–7):

- [x] Каркас: Maven-модули, `events-contract`, Flyway, init-скрипт баз и ролей, Dockerfile, Compose, CI; в каждом сервисе тест «контекст поднимается и миграции применяются».
- [x] account-service: счета, баланс, пополнение с идемпотентностью, история, внутренний атомарный перевод, аудит, JWT и владение счетами, защита `/internal/**`. Тесты включают гонки: 50 параллельных списаний, встречные переводы, одинаковые `transferId` и `Idempotency-Key`.
- [x] transfer-service: `POST /transfers` и `GET /transfers/{id}`, клиент account-service, фоновое добивание `PENDING`, outbox и публикация в Kafka. notification-service: потребитель с повторами и DLT, dispatcher с заменяемым каналом.
- [x] Доработки надёжности (решения 57–68), OpenAPI и Swagger UI (решения 69–70), мониторинг: Prometheus, алерты с тестами `promtool`, Grafana (решения 71–77), сценарии k6 и базовый замер 2026-12-01 (решения 78–80).
- [x] Ledger (решения 81–84) и сверка (решения 85–88): метрики `ledger.reconciliation.*`, три алерта, панели; имена метрик подтверждены выводом `/actuator/prometheus`.
- [x] Замер после ledger и подбор пула (решения 89–91): замедления не видно, цена ledger не выделена; пул 20 надёжного выигрыша не дал (хвост ожидания на `hot-recipient` хуже), оставлены 10 и `5s`, контрольная серия снята 2026-12-06; проверка `unbalanced_journal` оптимизации не требует, пока 2,7 с укладывается в интервал 5 минут.
- [x] Кэш баланса в Redis (решения 92–96): запись после коммита с проверкой `version` (Lua), панели 28–32. Замер (решение 97): ≈ +53% запросов/с и p95 −33% на `balance`; на записи (`transfers`) разницы за пределами шума нет.
- [x] Сбой потребителя notification-service (решения 98–99): причина — ошибка Kafka 4.1.1 (KAFKA-19888), образ заменён на 4.1.2; в окне нагрузки 2026-12-20 на 4.1.2 сбой не повторился, вопрос закрыт решением автора без повторных прогонов (решение 124); остаются алерт `NotificationConsumerLagNotDraining` и шаг сохранения журналов в `docs/load-testing.md`.
- [x] Комиссии и возврат перевода (решения 100–107): комиссия отправителя сверху, возврат в ledger и в transfer-service (`REVERSED`), событие и уведомление, проверка сверки `reversal`, счётчики и панели; замер записи без цены за пределами шума (`docs/load-testing.md`, решение 106)
- [x] payment-assistant (решения 108–115): диагностика в трёх сервисах, MCP-сервер, разбор моделью с проверкой ответа и повтором, 19 случаев evals, промпты v1 и v2. Прогоны автора (57 на версию, 3 на случай): верный код у v1 57,9 %, у v2 94,7 %, `UNVERIFIED` 38,6 % и 5,3 % (`payment-assistant/README.md`). Не решён случай 08 (`REVERSED_WITHOUT_JOURNAL`): v2 дала `UNVERIFIED` 3 из 3, модель принимает журнал `TRANSFER` за журнал возврата, проверка отклоняет такой `OK`; не исправлялось сознательно. Прогоны сделаны на файлах-фикстурах, не на живых сервисах

- [x] Веб-клиент, стадия 2 плана фронта (решения 125–133): все экраны, PWA, сквозные тесты, задача `web` в CI. Автор проверял по задачам на своём стенде, установку проверил на iPhone. Не проверено: Android; запуск `e2e.yml` на GitHub (кнопка появится после слияния в `main`). README по клиенту ещё не написан.

Проверка: `mvn verify` и `mvn -B verify` в CI зелёные, ручные проверки по чек-листам README пройдены (подтвердил автор).

- Известные пределы по базовому замеру (не исправлялись): публикация outbox и диспетчер уведомлений обрабатывают меньше 100 записей в секунду каждый; переводы одному получателю упираются в блокировку его счёта; пулы по 10 соединений заполняются.
- [x] Подготовка бэкенда к веб-клиенту, стадия 1 плана фронта (решения 116–124): refresh-токены с ротацией, ограничение частоты на Redis (вход, регистрация, обновление, поиск получателя, создание перевода), уведомление отправителю, публичный `GET /notifications` по JWT, `GET /transfers` (исходящие, входящие, все), `GET /accounts/lookup`, контрактные тесты событий, тест сбоя между возвратом и `markReversed`. Окно нагрузки (Kafka 4.1.2, остановка Redis) проведено автором 2026-12-20, цифры в `docs/load-testing.md`. Пределы: очередь outbox под долгой нагрузкой растёт (публикация около 60 событий/с) и сходит к нулю после неё, это предел пропускной способности, не сбой; снижение пропускной способности от прогона к прогону не диагностировано.


## 9. Дорожная карта

Базовая часть проекта сделана: сервисы, мониторинг, ledger, комиссии и возврат, ассистент (раздел 8). Дальше работа идёт стадиями по добавлению веб-клиента и размещению. Порядок стадий фиксированный; внутри стадии по пунктам.

### Стадии: клиент и размещение


**Стадия 1. До локального фронта** (подготовка бэкенда клиента)
1. ~~Дорожная карта в документах.~~ — сделано.
2. ~~Витрина: демо-данные одной командой, диаграмма последовательности перевода, блок «за 5 минут».~~ — сделано.
3. ~~Тест сбоя между возвратом денег и `markReversed` (решение 103).~~ — сделано.
4. ~~Контрактные тесты событий.~~ — сделано.
5. ~~Refresh-токены: хранение и ротация.~~ — сделано.
6. ~~Refresh-токены: повторное использование, гонка, очистка.~~ — сделано.
7. ~~Refresh-токены: HTTP (обновление, выход).~~ — сделано.
8. ~~Ограничение частоты на Redis: вход, регистрация, обновление токена.~~ — сделано.
9. ~~Ограничение частоты на Redis: создание перевода.~~ — сделано.
10. ~~Уведомление отправителю об успехе.~~ — сделано.
11. ~~Уведомление отправителю: совместимость ассистента.~~ — сделано.
12. ~~Публичный API уведомлений с JWT.~~ — сделано.
13. ~~Список переводов пользователя: исходящие.~~ — сделано.
14. ~~Список переводов пользователя: входящие и все.~~ — сделано.
15. ~~Поиск получателя.~~ — сделано.
16. ~~Окно нагрузочной проверки: Kafka 4.1.2 и недоступность Redis под нагрузкой.~~ — сделано.
17. ~~Документация стадии.~~ — сделано.

**Стадия 2. Локальный фронт** (React, TypeScript, Vite, PWA; клиент API из OpenAPI; CORS не нужен: в разработке запросы идут через прокси Vite)
Требование к интерфейсу выполнено: мобильный экран первым, ширины 390, 1280, 1536, 1920 и 2560 CSS-пикселей, контент не шире 1440 px; дизайн «тёмный финтех» со светлой темой (`docs/design/`), Mantine. Новая библиотека подключается только с согласия автора.
1. ~~Каркас: проект `web/`, тема Mantine, раскладка на пяти ширинах.~~ — сделано.
2. ~~Клиент API из OpenAPI, прокси Vite, обработка ошибок.~~ — сделано.
3. ~~Вход, регистрация, продление сессии, выход.~~ — сделано.
4. ~~Счета и пополнение.~~ — сделано.
5. ~~История операций счёта.~~ — сделано.
6. ~~Новый перевод: поиск получателя, отправка.~~ — сделано.
7. ~~Статус перевода (в том числе ответ 202).~~ — сделано.
8. ~~Список переводов, детали, возврат.~~ — сделано.
9. ~~Уведомления.~~ — сделано.
10. ~~PWA и установка на телефон локально.~~ — сделано.
11. ~~Сквозной тест на Playwright на пяти ширинах и двух темах.~~ — сделано.
12. Документация стадии: осталось `README.md`, `AGENTS.md`, `docs/design/README.md`.

**Стадия 3. Подготовка к размещению и размещение**
1. Production-Compose с обратным прокси (Caddy): наружу только прокси, `/internal/**`, `/actuator/**`, Postgres, Kafka и Redis закрыты; Swagger решаем закрыть; пересмотр лимитов памяти (transfer-service в замерах близок к пределу); доверие к `X-Forwarded-For` для ограничения частоты.
2. Секреты: значений по умолчанию нет (в том числе токена `/internal` и `DIAGNOSTICS_API_TOKEN`), сервис не стартует без настоящих; план размещения на машине (файл `.env` с правами 600, ключи JWT файлами, создаются один раз вручную, в образы и репозиторий не попадают).
3. Показ с компьютера автора через Funnel (вариант А). Можно остановиться на этом шаге, если его хватает; он же запасной для Oracle, если Б будет сделан.
4. Резервные копии Postgres вне машины и скрипт проверки восстановления; алерт на возраст последней копии.
5. Образы под amd64 и arm64 в CI, реестр, деплой: сначала по ручному запуску, затем выбираем push или pull. Совместимость образов с ARM проверить. Порядок выкатки: notification-service первым, перед миграцией резервная копия.
6. Виртуальная машина Oracle через Terraform (вариант Б), переезд с А из резервной копии как репетиция восстановления. Ассистент и Ollama на Oracle не размещаются.
7. Демо-режим интерфейса (заготовленные данные) добавляется только если при реальном показе сервер подводил.
8. Документация стадии.

Учесть из стадии 2: прокси отдаёт приложению запросы с `Accept: text/html` на `/notifications` и `/accounts/new` (решение 126); `index.html` и `sw.js` не кэшировать надолго, файлы `assets/` можно; для CSP Mantine нужен `style-src 'unsafe-inline'` или nonce; `REFRESH_TOKEN_COOKIE_SECURE=true`; установку на Android проверить после размещения.

**Стадия 4. После размещения**
1. Сквозная трассировка (OpenTelemetry) через HTTP и Kafka; хранение трасс на машине с ограниченной памятью выбрать в начале.
2. Опционально (по желанию автора и в любом порядке): хаос-тесты (остановить сервис посреди перевода, отключить Kafka); повторная обработка сообщений из DLT; холд и подтверждение с сагой; Kubernetes (kind), локально; конвертация валют (таблица курсов, котировка со сроком, позиции банка в ledger); доизмерение нагрузки (возвраты, `history`, индекс по `kind` для проверки `reversal`, решение 106); сравнение ассистента с правилами на живых данных (тяжёлое по времени, делать последним).
3. Документация стадии.

**Минорные** пункты (делать, только если упрёмся) перечислены ниже, в «Открытых вопросах», раздел «Минорные».

### Открытые вопросы

В порядке важности. После каждого пункта указано, где он стоит в дорожной карте (раздел 9).

1. **Повторная обработка сообщений из DLT.** Рост DLT виден по счётчику и логу (решение 58), но воспроизвести сообщения из `transfers.events.v1.DLT` автоматически нельзя, только разобрать вручную. → Стадия 4, п. 2 (опционально).
2. **Снижение пропускной способности от прогона к прогону** в окне 2026-12-20 (переводы в секунду 354, 173, 193, 145 при одинаковой нагрузке). Причина не выяснялась, гипотеза не проверена. → Стадия 4, п. 2 (доизмерение нагрузки).

Отложено из стадии 2 (веб-клиент), требует правки Java, в дорожной карте места пока нет; решать с автором после стадии 2:

- **`GET /auth/me`, имя и фамилия в БД** (новая миграция). Тогда клиент не теряет почту после перезагрузки и может здороваться по имени.
- **Имя контрагента в `GET /transfers`** вместо хвоста id счёта.
- **Расчёт комиссии до отправки** (отдельный эндпоинт), чтобы показывать «Комиссия / Спишется».
- **`reversibleUntil` в ответе перевода**: окно возврата сейчас продублировано на клиенте.
- **Тексты уведомлений** (notification-service): суммы без форматирования («5000.00 RUB»), неизвестная причина отказа показывается кодом.

Только клиент: правая колонка главной из макета (форма перевода, последние уведомления); обновление главной и истории при чужих изменениях.

Минорные:

- **Сервисный JWT вместо общего секрета** для `/internal/**` (решение 16), если понадобится.
- **Реальный канал уведомлений.** Отправка вне транзакции, аренда и повторы готовы (решения 59, 60); остаются выбор провайдера, ключи и шаблоны.
- **Неблокирующие retry-топики** вместо остановки партиции (решения 51, 57), если задержки на временных ошибках станут проблемой.
- **Пропускная способность публикации outbox.** Под долгой нагрузкой очередь растёт (в окне до ≈430 тыс. событий) и сходит к нулю после неё; публикация идёт пакетами (решение 40). Не сбой, а предел. Если понадобится выше, менять размер пакета и интервал, измерив заново.
- Publisher держит соединение пула и блокировки при медленном (не упавшем) брокере: время прохода ограничено `batch-size × send-timeout` (решение 40).
- Случай 08 evals (`REVERSED_WITHOUT_JOURNAL`) на промпте v2 не решается: модель принимает журнал `TRANSFER` за журнал возврата и на повторе дословно повторяет ответ (лог прогона `-Deval.cases=08`). Проверка по таблице отклоняет такой `OK`, до пользователя он не доходит. Возможная правка (замечание проверки с фактами о видах журналов, потом полный перепрогон v2) не делалась сознательно.
- **Поиск по описанию операции** средствами Postgres (`tsvector`, GIN), если понадобится выписка с поиском.
- Токен `/internal` по умолчанию в Compose и `.env.example` известен: допустимо локально, для любого другого окружения значение по умолчанию нужно убрать. → Стадия 3, п. 2.
- DLT публикует в ту же партицию, что у исходного сообщения (решение 52): при росте числа партиций основного топика отправка в DLT перестанет работать, пока не увеличат и DLT.

Решено:

- ~~Сбой потребителя notification-service~~ — закрыт (решения 98–99, 124): причина в ошибке Kafka 4.1.1 (KAFKA-19888), образ заменён на 4.1.2, в окне нагрузки 2026-12-20 сбой не повторился. Если отставание появится снова, сохранить журналы Kafka и сервиса и вывод `kafka-consumer-groups --describe` до перезапуска (шаг 7 в `docs/load-testing.md`).
- ~~Refresh-токены~~ — реализовано (решение 116).
- ~~Уведомление отправителю об успехе~~ — реализовано (решение 118).
- ~~Куда вынести DTO внутреннего API~~ — продублированы в transfer-service (решение 32).
- ~~Нужен ли `GET /internal/transfers/{id}` для добивания `PENDING`~~ — нет, повторный `POST` с тем же `transferId` безопасен и используется.
- ~~Ограничивать ли точность суммы по `currencies.minor_units`~~ — решено (решение 66).
- ~~Нужен ли `GET /accounts` для списка счетов текущего пользователя~~ — решено (решение 67).
- ~~Как защитить фоновое добивание от постоянно «отравленных» переводов~~ — решено (решение 64).
- ~~Блокировка очереди outbox «ядовитым» событием~~ — решено (решение 61).
- ~~Очистка опубликованных строк `outbox_events`~~ — решено (решение 62).
- ~~Вынести имя заголовка `event-id` в `events-contract`~~ — решено (решение 63).
- ~~Что делать с `FAILED` уведомлениями~~ — решено (решения 59, 60); часть про DLT вынесена в п. 1.
