# transfers-springboot

[![CI](https://github.com/AntonSpas/transfers-springboot/actions/workflows/ci.yml/badge.svg)](https://github.com/AntonSpas/transfers-springboot/actions/workflows/ci.yml)

Мини-платёжное ядро на Spring Boot: счета, идемпотентные переводы между ними и уведомления о результате, плюс [веб-клиент](#веб-клиент) на React.
Учебный проект для отработки микросервисной архитектуры, согласованности данных и тестирования на реальных зависимостях.

Java 21 · Spring Boot 3.5 · PostgreSQL 17 · Apache Kafka · Testcontainers · Docker Compose · React · TypeScript · Playwright

Отдельно лежит [payment-assistant](#payment-assistant): помощник поддержки на Spring Boot 4.2, Spring AI 2.1, MCP и Ollama, который отвечает на вопрос «что случилось с переводом» и ничего не меняет.

Репозиторий: https://github.com/AntonSpas/transfers-springboot · [Попробовать за 5 минут](#попробовать-за-5-минут) · [Веб-клиент](#веб-клиент) · [Попробовать в Swagger UI](#попробовать-в-swagger-ui)

Мониторинг и замеры: [дашборд Grafana](#мониторинг) (http://localhost:3000 после запуска с профилем `monitoring`), [результаты нагрузочного теста](docs/load-testing.md).

## Что здесь интересного

| Проблема | Как решена | [Решения](docs/decisions.md) |
|---|---|---|
| Повтор запроса не должен списать деньги дважды | Идемпотентность на четырёх уровнях: перевод клиента, вызов account-service по `transferId`, пополнение, обработка события в notification-service | 4, 13, 33, 47 |
| Параллельные операции над деньгами | Баланс и проводки меняются одной транзакцией, счета блокируются в порядке id (без взаимных блокировок), ожидание блокировки ограничено; проводки неизменяемы | 5, 7, 14 |
| Событие не должно потеряться между БД и Kafka | Transactional outbox: событие пишется вместе с переводом, отправляется отдельно, доставка at-least-once | 6, 38–41 |
| Ответ account-service потерян: деньги могли уйти | Перевод остаётся `PENDING`, фоновая задача повторяет вызов с тем же `transferId`; после предела нужен разбор человеком, автоматического `FAILED` нет | 35, 64 |
| Одно плохое сообщение или сбой не должны останавливать поток | Повторы и DLT у потребителя, «парковка» событий outbox, повторы отправки уведомлений; всё видно в метриках | 57–62 |
| Тесты на настоящих зависимостях | PostgreSQL, Kafka и Redis в Testcontainers, в том числе тесты на гонки; CI на каждый pull request | 20, 44, 56 |
| Баланс должен совпадать с проводками | Двойная запись (ledger): `accounts.balance` остаётся материализованным столбцом, отложенный триггер проверяет баланс журнала на коммите, фоновая сверка с метриками и алертами ничего не исправляет сама | 81–88 |
| Чтение баланса нагружает базу | Кэш в Redis: запись нового значения после коммита с проверкой `version` (Lua), владелец проверяется и при попадании, Redis необязателен; на `balance` ≈ +53% запросов/с, на записи (`transfers`) разницы за пределами шума нет | 92–97 |
| Что происходит под нагрузкой | Prometheus, Grafana, алерты с тестами, сценарии k6 и замеры с оговорками | 71–80, 89–91, 97 |
| Разобрать, что случилось с переводом | Агент на локальной модели читает три сервиса только через GET, ответ проверяет Java по полученным данным и таблице кодов; оценка на 19 случаях в `payment-assistant/README.md` | 108–115 |

## Архитектура

```mermaid
flowchart LR
    C([Клиент])
    A["account-service<br/>пользователи, счета, проводки, выдача JWT"]
    T["transfer-service<br/>переводы, outbox"]
    K[("Kafka<br/>transfers.events.v1")]
    N["notification-service<br/>уведомления"]
    C -->|JWT| A
    C -->|JWT| T
    T -->|"REST /internal"| A
    T -->|события| K
    K --> N
    R[("Redis<br/>кэш баланса, счётчики лимитов")]
    A -.-> R
    T -.->|"лимит перевода"| R
    C -->|"JWT, GET /notifications"| N
    P["payment-assistant<br/>только чтение, Ollama, MCP"]
    P -.->|"GET /internal/diagnostics"| T
    P -.->|"GET /internal/diagnostics"| A
    P -.->|"GET /internal/diagnostics"| N
```

Пунктир к Redis означает необязательную зависимость: при недоступном Redis баланс читается из базы, а лимиты пропускают запросы. В диаграммы перевода Redis не добавлен: он не участвует в самом переводе.

## Как проходит перевод

Успешный перевод от запроса клиента до отправки уведомления. Вызов account-service идёт вне транзакций transfer-service, а событие пишется в одной транзакции со статусом.

```mermaid
sequenceDiagram
    autonumber
    participant C as Клиент
    participant T as transfer-service
    participant TD as transfer_db
    participant A as account-service
    participant AD as account_db
    participant K as Kafka
    participant N as notification-service
    participant ND as notification_db

    C->>T: POST /transfers (JWT, Idempotency-Key)
    T->>TD: перевод в статусе PENDING (короткая транзакция)
    T->>A: POST /internal/transfers (transferId, X-Internal-Token)
    rect rgba(127, 127, 127, 0.12)
        Note over A,AD: одна транзакция
        A->>AD: блокировка обоих счетов в порядке id
        A->>AD: балансы и проводки
        A->>AD: журнал ledger TRANSFER с записями
    end
    A-->>T: выполнено (fee, toOwnerId)
    rect rgba(127, 127, 127, 0.12)
        Note over T,TD: одна транзакция
        T->>TD: PENDING → COMPLETED
        T->>TD: TransferCompleted в outbox_events
    end
    T-->>C: 201, COMPLETED

    Note over T,K: асинхронно, по расписанию
    T->>TD: выбрать неопубликованные события
    T->>K: transfers.events.v1 (ключ = id перевода)
    T->>TD: published_at

    K->>N: TransferCompleted
    N->>ND: уведомление NEW (дубль события отсекается)
    N-->>K: коммит смещения после записи в БД

    Note over N,ND: dispatcher, по расписанию
    N->>ND: NEW → SENDING (аренда)
    N->>N: отправка через канал (сейчас запись в лог)
    N->>ND: SENDING → SENT
```

Если account-service не ответил определённо, клиент получает 202, а перевод остаётся `PENDING`: фоновая задача повторит вызов с тем же `transferId`. Если денег не хватает, перевод становится `FAILED`, и уведомление получает отправитель.

Возврат идёт по той же схеме: сначала деньги в account-service, затем статус и событие одной транзакцией.

```mermaid
sequenceDiagram
    autonumber
    participant C as Клиент
    participant T as transfer-service
    participant A as account-service
    participant K as Kafka
    participant N as notification-service

    C->>T: POST /transfers/{id}/reversal
    T->>T: перевод свой и в статусе COMPLETED
    T->>A: POST /internal/transfers/{id}/reversal
    A->>A: одна транзакция: обратные проводки, журнал ledger REVERSAL
    A-->>T: выполнено (повтор вернёт тот же результат)
    T->>T: одна транзакция: COMPLETED → REVERSED, TransferReversed в outbox
    T-->>C: 201, REVERSED
    T->>K: публикация из outbox
    K->>N: TransferReversed
    N->>N: уведомление получателю исходного перевода, затем отправка
```

## Требования

Java 21, Maven 3.9+, Docker (с Compose v2).

## Быстрый старт

```bash
# 0. Ключи JWT (один раз): закрытый нужен account-service, открытый и ему, и transfer-service, и notification-service. keys/ в .gitignore
./scripts/gen-keys.sh

# 1. Инфраструктура (Postgres, Kafka, Redis). Значения по умолчанию подходят для локальной разработки;
#    чтобы переопределить пароли: cp .env.example .env
docker compose up -d

# 2. Сборка и тесты (Testcontainers поднимает свой PostgreSQL и Kafka, нужен запущенный Docker;
#    образ apache/kafka:4.1.2 скачивается при первом запуске тестов transfer-service)
mvn verify

# 3a. Сервисы из IDE: запустите *Application классы (порты 8081/8082/8083 заданы по умолчанию).
#     account-service нужны пути JWT_PRIVATE_KEY_PATH и JWT_PUBLIC_KEY_PATH, transfer-service и notification-service только JWT_PUBLIC_KEY_PATH (см. .env.example)
# 3b. ...или всё в контейнерах:
docker compose --profile apps up -d --build

# Проверка
curl http://localhost:8081/actuator/health
curl http://localhost:8082/actuator/health
curl http://localhost:8083/actuator/health
```

Полный сброс (в том числе данных БД и метрик): `docker compose --profile apps --profile monitoring down -v`.
Пароли БД применяются только при первом создании тома, после их смены нужен `down -v`.

Остановить только сервисы приложения, не трогая Postgres, Kafka и Redis:
`docker compose stop account-service transfer-service notification-service`
(`down` с `--profile apps` удаляет и инфраструктуру с общей сетью, а `restart: unless-stopped` поднимет контейнеры снова после перезапуска Docker).

Порт хоста 8081 один: если контейнер account-service запущен, то `mvn spring-boot:run` на этом же порту не стартует. Остановите контейнер или задайте другой порт: `SERVER_PORT=8091`.

## Попробовать за 5 минут

Нужны Docker с Compose v2 и ключи JWT. Первая сборка образов занимает дополнительное время.

```bash
# 1. Ключи JWT (один раз; на Windows из Git Bash)
./scripts/gen-keys.sh

# 2. Всё в контейнерах, вместе с Prometheus и Grafana
docker compose --profile apps --profile monitoring up -d --build

# 3. Когда сервисы стали healthy (docker compose ps): демо-данные
docker compose run --rm k6 run demo-seed.js
```

Скрипт создаст трёх пользователей и переводы в статусах `COMPLETED`, `FAILED` (нет денег) и `REVERSED`, а в конце напечатает их id, логины и готовую команду для ассистента. Запускать можно сколько угодно раз: у каждого запуска свои пользователи.

Что посмотреть:

- **Swagger UI:** http://localhost:8082/swagger-ui.html. Войдите напечатанным пользователем через `POST /auth/login` в [account-service](http://localhost:8081/swagger-ui.html), вставьте токен в **Authorize** и откройте `GET /transfers/{id}` с id из вывода.
- **Уведомления:** `docker compose logs notification-service`.
- **Grafana:** http://localhost:3000, пользователь `admin`, пароль по умолчанию `grafana_dev_password`.
- **Ассистент:** команда из вывода скрипта разбирает отказанный перевод. Ассистент в Compose не входит, ему нужны Ollama и отдельный запуск, см. [payment-assistant](#payment-assistant).

Дополнительно:

- **Комиссия:** задайте `TRANSFER_FEE_PERCENT=1` в `.env`, выполните `docker compose --profile apps up -d account-service` и запустите скрипт снова.
- **Перевод в `PENDING`:** `docker compose run --rm k6 run -e PENDING=true demo-seed.js`. Скрипт попросит остановить account-service из второго терминала и скажет, когда запустить его обратно.

## Веб-клиент

Веб-приложение в `web/` (React, TypeScript, Vite, Mantine, PWA): регистрация и вход, счета и пополнение, перевод по почте получателя, история и возврат, уведомления. Мобильный экран и десктоп, светлая и тёмная темы. Работает с локальным бэкендом: запросы идут через прокси Vite, поэтому CORS не нужен.

Нужны Node 26 (минимум 22.22) и запущенные сервисы (шаги 0 и 3b из «Быстрого старта»).

```bash
cd web
npm ci
npm run dev          # http://localhost:5173
```

Зарегистрируйте двух пользователей (второго в окне инкогнито), откройте обоим рублёвый счёт, пополните один и переведите деньги по почте второго.

### Проверки

```bash
npm run lint && npm run typecheck && npm test && npm run build     # бэкенд не нужен
npm run preview                                                    # собранное приложение, http://localhost:4173
```

Сквозные тесты Playwright идут против настоящего стенда, поэтому лимиты частоты на время прогона отключаются (команда из корня репозитория):

```bash
RATE_LIMIT_ENABLED=false docker compose --profile apps up -d --build
cd web
npx playwright install chromium    # один раз
npm run e2e                        # сам соберёт приложение и поднимет его на порту 4175
npx playwright show-report         # шаги и снимки экрана
```

Тесты проходят перевод и возврат между двумя пользователями и страницы на ширинах 390–2560 в обеих темах. Каждый прогон создаёт новых пользователей `e2e-…@example.test`. В CI на каждый pull request идут lint, typecheck, тесты и сборка клиента; сквозные тесты запускаются вручную (Actions → E2E).

### Открыть на телефоне

Телефон и компьютер в одной Wi-Fi сети. Service worker и установка на экран работают только по HTTPS, сертификат делает [mkcert](https://github.com/FiloSottile/mkcert). Команды из Git Bash, `192.168.1.5` замените на IP компьютера (`ipconfig`):

```bash
# mkcert: winget install FiloSottile.mkcert, затем новый терминал
cd web
mkcert -install
mkdir -p certs
mkcert -cert-file certs/lan.pem -key-file certs/lan-key.pem 192.168.1.5 localhost 127.0.0.1
printf 'DEV_HTTPS_CERT=certs/lan.pem\nDEV_HTTPS_KEY=certs/lan-key.pem\n' > .env.local   # перезапишет файл
npm run build && npm run preview
```

В выводе должны быть `https://` и строка `Network`. Брандмауэру Windows разрешите Node в частной сети.

1. `mkcert -CAROOT` покажет папку с `rootCA.pem`. Передайте на телефон только этот файл; `rootCA-key.pem` никому не отдавайте.
2. iPhone: установите профиль в Настройках, затем включите доверие: Основные → Об этом устройстве → Доверие сертификатам.
3. Откройте `https://192.168.1.5:4173` в Safari, затем «Поделиться» → «На экран „Домой“».

Приложение на телефоне хранит только интерфейс: без запущенных `preview` и сервисов оно покажет «Нет связи с сервером». После проверки удалите `.env.local`, чтобы сервер не был открыт в сеть. Если IP компьютера изменится, нужен новый сертификат и повторная установка. Проверено на iPhone, на Android не проверялось.

## Попробовать в Swagger UI

Запустите всё в контейнерах (шаги 0 и 3b выше). Описание API генерируется из кода (OpenAPI):

| Сервис | Swagger UI | Описание в JSON |
|---|---|---|
| account-service | http://localhost:8081/swagger-ui.html | http://localhost:8081/v3/api-docs |
| transfer-service | http://localhost:8082/swagger-ui.html | http://localhost:8082/v3/api-docs |

Сценарий (кнопка **Try it out** у каждого метода):

1. В account-service вызовите `POST /auth/register` дважды: для отправителя и получателя (с именем и фамилией). Сохраните оба `accessToken`.
2. Нажмите **Authorize**, вставьте токен получателя (без слова `Bearer`), создайте счёт `POST /accounts` с `{"currency": "RUB"}` и скопируйте его `id`.
3. В том же окне выйдите (**Logout**), авторизуйтесь токеном отправителя, создайте второй счёт и пополните его: `POST /accounts/{id}/deposits`, в `Idempotency-Key` любая новая строка.
4. В transfer-service нажмите **Authorize** с токеном отправителя и выполните `POST /transfers` с новым `Idempotency-Key`: ответ 201 и `COMPLETED`.
5. Повторите тот же запрос с тем же ключом: 200 и тот же `id`, деньги повторно не списываются.
6. Отправка уведомления получателю видна в логе: `docker compose logs notification-service`.

Токен живёт 15 минут, после этого войдите снова через `POST /auth/login`. Описание и страница открыты без токена;
`API_DOCS_ENABLED=false` отключает их (например, если сервисы доступны посторонним). Внутренние пути `/internal/**` в описание не входят.

## account-service

Владелец балансов и проводок, выдаёт JWT. Все эндпоинты, кроме `/auth/*`, health, prometheus и описания API ([Swagger UI](#попробовать-в-swagger-ui)), требуют `Authorization: Bearer <token>`.

| Метод и путь | Назначение |
|---|---|
| `POST /auth/register` `{email, password, firstName, lastName}` | регистрация, сразу возвращает токен; 201. Имя и фамилия: 2–50 символов, русские или латинские буквы (оба поля на одном алфавите); дефис, апостроф, пробел только между буквами |
| `GET /auth/me` | свой профиль `{userId, email, firstName, lastName}` (нужен access-токен) |
| `POST /auth/login` `{email, password}` | вход; 200 |
| `POST /auth/refresh` (без тела, cookie `refresh_token`) | новая пара токенов с ротацией; 200 |
| `POST /auth/logout` | выход: отзыв цепочки refresh-токенов; всегда 204 |
| `GET /accounts/lookup?email=&currency=` | счёт получателя по почте и валюте: `{accountId, currency, recipientName}` (имя в виде «Анна П.», `null` без имени); 404 `RECIPIENT_NOT_FOUND` |
| `POST /accounts` `{currency}` | создать счёт текущего пользователя |
| `GET /accounts` | свои счета: по валюте, затем по времени открытия; без пагинации |
| `GET /accounts/{id}`, `GET /accounts/{id}/balance` | счёт, баланс (только владельцу) |
| `POST /accounts/{id}/deposits` | пополнение (только владельцу); заголовок `Idempotency-Key` обязателен |
| `GET /accounts/{id}/transfer-fee?amount=` | комиссия перевода со своего счёта до отправки: `{amount, currency, fee, total}`; баланс не проверяется |
| `GET /accounts/{accountId}/transactions` | история операций (только владельцу), новые сверху, пагинация |

Ответ `/auth/*`: `{ userId, accessToken, tokenType, expiresIn }`. Токен — RS256, живёт 15 минут. Refresh-токен приходит только в cookie `refresh_token` (`HttpOnly`, `SameSite=Strict`, `Path=/auth`; `Secure` задаёт `REFRESH_TOKEN_COOKIE_SECURE`): непрозрачный, в базе хранится только его хэш, живёт 7 суток, вся цепочка не дольше 30; каждое обновление выдаёт новый, повтор уже использованного отзывает всю цепочку. Все отказы `/auth/refresh` дают один 401 `INVALID_REFRESH_TOKEN`; выданные access-токены после выхода живут до конца срока. Поиск получателя подтверждает, что адрес зарегистрирован (иначе получателя не выбрать), поэтому ограничен 20 запросами за 10 минут на пользователя.

Ограничение частоты (Redis, фиксированное окно; 429 `RATE_LIMITED` и `Retry-After`): вход 10 за 15 минут, регистрация 10 за час, обновление токена 30 за минуту, поиск получателя 20 за 10 минут. Параметры: `RATE_LIMIT_<ПРАВИЛО>_LIMIT` и `_WINDOW`, выключатель `RATE_LIMIT_ENABLED=false`. Адрес берётся из `remoteAddr`, `X-Forwarded-For` не используется. Недоступный Redis запросы не блокирует. Нагрузочные сценарии k6 регистрируют сотни пользователей с одного адреса: запускайте с `RATE_LIMIT_ENABLED=false` (кроме окна проверки, см. `docs/load-testing.md`).
Пароль 8–72 символа. Ошибки: 409 `EMAIL_ALREADY_REGISTERED`, 401 `INVALID_CREDENTIALS`, 400 `VALIDATION_FAILED` / `INVALID_PASSWORD`;
без токена или с плохим токеном — 401 `UNAUTHORIZED`, чужой счёт — 403 `FORBIDDEN`, несуществующий — 404.

Пример:

```bash
TOKEN=$(curl -s -X POST localhost:8081/auth/register -H 'Content-Type: application/json' \
  -d '{"email":"a@example.com","password":"password123","firstName":"Anna","lastName":"Petrova"}' | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')
curl -s -X POST localhost:8081/accounts -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{"currency":"RUB"}'
```

Внутреннее API для transfer-service: `POST /internal/transfers` — атомарный перевод между счетами в одной транзакции;
в запросе есть `initiatorId`, и счёт списания должен принадлежать ему (иначе 403).
Доступ только с заголовком `X-Internal-Token`, значение берётся из переменной `INTERNAL_API_TOKEN`
(по умолчанию для разработки `internal_dev_token`; в любом общем окружении задайте своё, при пустом значении приложение не стартует).
Возврат перевода (вызывает transfer-service): `POST /internal/transfers/{transferId}/reversal` с телом `{initiatorId}` и тем же заголовком `X-Internal-Token`. Ответы: 201 (выполнен), 200 (повтор: прежний результат), 403 (инициатор не владелец счёта списания), 404 `TRANSFER_NOT_FOUND`, 409 `REVERSAL_INSUFFICIENT_FUNDS` или `REVERSAL_WINDOW_EXPIRED`.

Комиссия перевода и окно возврата: `TRANSFER_FEE_PERCENT` (процент от суммы, по умолчанию 0: комиссия выключена; платит отправитель сверху) и `REVERSAL_WINDOW` (по умолчанию 24h). Минимум комиссии по валютам задаётся в `application.yml` (`app.fees.transfer.minimum`) или переменной `APP_FEES_TRANSFER_MINIMUM_<ВАЛЮТА>` при запуске вне Compose; округление `HALF_UP` до знаков валюты.

Поведение, на которое можно опираться клиенту:
- ошибки приходят в едином формате `ApiError { timestamp, status, code, message, violations[] }`;
- 201 — операция выполнена, 200 — повтор с тем же ключом и теми же параметрами (деньги не двигаются), 409 — тот же ключ с другими параметрами;
- 503 + `Retry-After: 1` — временный сбой блокировки, операция ничего не изменила, повтор с тем же ключом безопасен;
- проводки, аудит и двойная запись (`ledger_journals`, `ledger_entries`) неизменяемы (триггеры БД);
- сумма пополнения и перевода не может быть точнее валюты (у RUB, USD и EUR два знака после запятой, нули в конце не считаются): 422 `INVALID_AMOUNT_PRECISION`, без округления. Повтор уже выполненной операции с тем же ключом по-прежнему возвращает сохранённый результат.

Переменные окружения: `SERVER_PORT` (по умолчанию 8081), `INTERNAL_API_TOKEN`, `JWT_PRIVATE_KEY_PATH`, `JWT_PUBLIC_KEY_PATH` (без значений по умолчанию: без ключей сервис не стартует); параметры подключения к БД — в `application.yml`.

Ключи JWT: `scripts/gen-keys.sh` создаёт `keys/private.pem` и `keys/public.pem`. Для запуска из IDE или `mvn spring-boot:run` укажите абсолютные пути в `.env` (Windows: прямые слэши, `C:/Projects/...`) — `.env` подхватывается через `spring.config.import`.
В Docker Compose ключи монтируются в `/keys` только для чтения, пути в контейнере заданы в `docker-compose.yml`. На Linux файл `private.pem` с правами 600 может быть недоступен пользователю внутри контейнера: тогда дайте ему чтение (`chmod 644`, только для локальной разработки).
Закрытый ключ нужен только account-service; transfer-service получает лишь `public.pem` (в Compose монтируется один этот файл, а не вся папка `keys`). Если `keys/public.pem` не создан до `docker compose up`, Docker создаст вместо файла пустую папку: сначала выполните `./scripts/gen-keys.sh`.

Интеграционные тесты идут на реальном Postgres через Testcontainers (нужен запущенный Docker). Классы называются `*Test`: в CI работает только Surefire.
Проверка одного модуля: `mvn -pl account-service -am clean verify`.

## transfer-service

Публичное API переводов. Проверяет JWT только по **публичному** ключу, хранит переводы и статусы, вызывает account-service (`POST /internal/transfers`), добивает зависшие переводы, пишет события в outbox и публикует их в Kafka. Все эндпоинты, кроме health, prometheus и описания API ([Swagger UI](#попробовать-в-swagger-ui)), требуют `Authorization: Bearer <token>` (токен выдаёт account-service). Инициатор перевода это `sub` токена, в теле запроса его нет.

| Метод и путь | Назначение |
|---|---|
| `POST /transfers` `{fromAccountId, toAccountId, amount, currency}` + заголовок `Idempotency-Key` | создать перевод; ключ обязателен, до 100 символов |
| `GET /transfers/{id}` | перевод (только инициатору); `senderName`, `recipientName` в виде «Анна П.» или `null`; `reversibleUntil` (до какого момента можно вернуть) только у `COMPLETED` |
| `GET /transfers?direction=outgoing\|incoming\|all&status=&from=&to=&page=&size=` | список переводов пользователя, новые сверху; `direction` по умолчанию `all`; входящие только `COMPLETED` и `REVERSED`, у получателя без `fee` и `failureReason`; перевод себе показан один раз как исходящий; 400 `INVALID_LIST_PARAMETER` |
| `POST /transfers/{id}/reversal` | вернуть свой перевод целиком, один раз ([ниже](#возврат-перевода)) |

Ответ: `{ id, fromAccountId, toAccountId, amount, fee, currency, status, failureReason, createdAt, updatedAt, reversedAt }`, `status` это `PENDING`, `COMPLETED`, `FAILED` или `REVERSED`; `reversedAt` заполнен только у `REVERSED`. `amount` получает получатель, `fee` отправитель платит сверх суммы (со счёта списывается `amount + fee`); до завершения, при отказе и у переводов без комиссии `fee` равен 0.

Ответы `POST /transfers`:

| Код | Когда |
|---|---|
| 201 | перевод создан и обработан сейчас: `COMPLETED`, либо `FAILED` с `failureReason` (`INSUFFICIENT_FUNDS`, `CURRENCY_MISMATCH`, `ACCOUNT_NOT_FOUND`, `FORBIDDEN`, `INVALID_AMOUNT_PRECISION`) |
| 200 | повтор с тем же ключом и теми же параметрами: возвращается сохранённое состояние; если перевод был `PENDING`, он сначала дообрабатывается |
| 202 | перевод принят, но account-service недоступен: статус `PENDING`, его добьёт фоновая задача; повторите запрос с тем же ключом |
| 409 `IDEMPOTENCY_KEY_REUSED` | тот же ключ с другими параметрами; лечится только новым ключом |
| 422 `SAME_ACCOUNT` | счета совпадают |
| 400 `INVALID_IDEMPOTENCY_KEY`, `VALIDATION_FAILED` | нет или неверный ключ, неверное тело (сумма больше 0, до 15 и 4 знаков, валюта из 3 заглавных букв) |
| 502 `UPSTREAM_ERROR` | account-service ответил так, что это ошибка конфигурации или баг (например, неверный секрет); перевод остаётся `PENDING`, подробности только в логах |
| 401 `UNAUTHORIZED` | нет, просрочен или неверен токен |

`GET /transfers/{id}`: 404 `TRANSFER_NOT_FOUND`, если перевода нет; 403 `FORBIDDEN`, если он чужой (роль ADMIN обхода не даёт). Проверка существования идёт первой.

Правило для клиента то же, что в account-service: 202 и 503 значат «повторите с тем же `Idempotency-Key`».

Как устроена обработка: перевод вставляется в `PENDING` короткой транзакцией, вызов account-service идёт **вне транзакции** (таймаут соединения 2 с, чтения 8 с, до трёх попыток с тем же `transferId`), затем короткая транзакция ставит `COMPLETED` или `FAILED`, и только из `PENDING`. Если account-service недоступен, перевод остаётся `PENDING`, и раз в `interval` фоновая задача (`@Scheduled`, `FOR UPDATE SKIP LOCKED`) дообрабатывает переводы, у которых с последней попытки (или с создания) прошло `min-age`; первыми те, чья попытка давнее. account-service идемпотентен по `transferId`, поэтому повторы не двигают деньги дважды. Таймаут чтения 8 с больше `lock_timeout` account-service (5 с); при зависшем account-service `POST` может отвечать дольше 24 с.

### Возврат перевода

`POST /transfers/{id}/reversal` (JWT, тела нет). Условия: перевод свой (владелец счёта списания, чужой — 403), статус `COMPLETED` (иначе 409 `TRANSFER_NOT_REVERSIBLE`) и окно `app.reversal.window` (переменная `REVERSAL_WINDOW`, по умолчанию 24 часа от проводки списания, позже — 409 `REVERSAL_WINDOW_EXPIRED`). Получатель возвращает `amount`, отправитель получает `amount + fee`. Если у получателя уже нет этой суммы: 409 `REVERSAL_INSUFFICIENT_FUNDS`, деньги не двигаются, перевод остаётся `COMPLETED`. Ответы: 201 (возвращён сейчас, `REVERSED`, заполнен `reversedAt`), 200 (уже был возвращён: тот же результат), 404 `TRANSFER_NOT_FOUND`, 502 `UPSTREAM_ERROR`, 503 (`ACCOUNT_SERVICE_UNAVAILABLE`, `RESOURCE_BUSY`, `CONCURRENT_MODIFICATION`: повторите запрос).

Как устроено: transfer-service вызывает внутреннее API account-service вне транзакции, затем короткой транзакцией ставит `REVERSED` и пишет событие `TransferReversed` в outbox. Если сервис упал между этими шагами, деньги уже возвращены, а статус остаётся `COMPLETED`; повторный запрос не двигает деньги второй раз. Отказ в возврате (нет денег у получателя, окно прошло) нигде не сохраняется. Выкатывайте сначала notification-service, потом transfer-service: старый потребитель отправит событие `TransferReversed` в DLT.

### Предел добивания `PENDING`

После `max-attempts` (20) неудачных фоновых попыток или через `max-age` (24 ч) после создания перевод больше не берётся фоновой задачей. Он остаётся `PENDING`: в `FAILED` автоматически не переводится, потому что деньги могли уйти. В лог один раз пишется ERROR (`... reached the automatic retry limit ...`), метрика `transfer.pending.stuck` показывает число таких переводов. Повторный `POST` клиента с тем же ключом обрабатывает перевод как обычно.

С значениями по умолчанию одиночный перевод исчерпывает 20 попыток примерно за 20–30 минут недоступности account-service. Чтобы переживать более долгие сбои, увеличьте `app.pending-retry.max-attempts` (до 1000).

```bash
# какие переводы зависли
docker compose exec postgres psql -U postgres -d transfer_db \
  -c "select id, created_at, retry_attempts, last_attempt_at, retry_exhausted_at from transfers where status = 'PENDING'"
# вернуть в автоматическое добивание после устранения причины (действует, только пока перевод моложе max-age)
docker compose exec postgres psql -U postgres -d transfer_db \
  -c "update transfers set retry_attempts = 0, last_attempt_at = null, retry_exhausted_at = null where id = '<id>' and status = 'PENDING'"
```

Переменные окружения: `SERVER_PORT` (по умолчанию 8082), `JWT_PUBLIC_KEY_PATH` (без значения по умолчанию: без ключа сервис не стартует), `INTERNAL_API_TOKEN` (тот же секрет, что у account-service; по умолчанию `internal_dev_token`, пустое значение останавливает старт), `ACCOUNT_SERVICE_URL` (по умолчанию `http://localhost:8081`), `PENDING_RETRY_ENABLED` (по умолчанию `true`), `OUTBOX_ENABLED` (по умолчанию `true`), `SPRING_KAFKA_BOOTSTRAP_SERVERS` (по умолчанию `localhost:29092`, в Compose `kafka:9092`). Таймауты, число попыток и параметры добивания (`app.pending-retry.interval`, `min-age`, `batch-size`, `max-attempts`, `max-age`), параметры публикации и очистки (`app.outbox.interval`, `batch-size`, `send-timeout`, `max-attempts`, `cleanup.*`) и настройки продюсера Kafka лежат в `application.yml`.

Outbox и события: когда перевод получает финальный статус, в той же транзакции в таблицу `outbox_events` пишется событие (`TransferCompleted` или `TransferFailed`), и только если переход статуса реально произошёл (повторная обработка и гонка двух обработчиков события не дублируют). Отдельный проход раз в `app.outbox.interval` (по умолчанию 1 с) берёт неотправленные события (`FOR UPDATE SKIP LOCKED`, самые старые первыми, не больше `batch-size`), отправляет их в топик `transfers.events.v1` по порядку и ставит `published_at` после подтверждения брокера. Ключ сообщения это id перевода, заголовки: `event-type` (тип события) и `event-id` (уникальный id, по нему потребитель отбрасывает повторы). Доставка at-least-once: при сбое между отправкой и отметкой событие уйдёт повторно. Если брокер недоступен, сервис продолжает работать, события копятся в таблице и уходят после восстановления; проход обрывается на первой ошибке, чтобы не нарушать порядок (исключение: «запаркованные» события, см. ниже). `OUTBOX_ENABLED=false` отключает публикацию (и создание топика), запись в `outbox_events` при этом продолжается. Причины решений: `docs/decisions.md`, пункты 38–45 и 61–63.

transfer-service использует Redis только для лимита создания перевода (30 в минуту на пользователя, только `POST /transfers`, включая повторы; 429 `RATE_LIMITED`; `RATE_LIMIT_TRANSFER_LIMIT`, `RATE_LIMIT_TRANSFER_WINDOW`, `RATE_LIMIT_ENABLED`). Недоступный Redis перевод не блокирует. Переводы, завершённые до миграции V6, получателю не видны как входящие.

### Запаркованные события и очистка outbox

Если событие не отправляется из-за него самого (слишком большая запись, ошибка сериализации, недопустимая запись, метка времени или имя топика), попытки считаются в `outbox_events.attempts`. Пока их меньше `app.outbox.max-attempts` (10), проход останавливается на этом событии; затем событие «паркуется» (`parked_at`), в лог пишется ERROR, растёт `outbox.parked`, и очередь идёт дальше. Таймауты и недоступность Kafka не считаются. Ошибка топика при неверной настройке затронет все события: после исправления верните их.

```bash
# что запарковано и почему
docker compose exec postgres psql -U postgres -d transfer_db \
  -c "select id, aggregate_id, type, attempts, last_error, parked_at from outbox_events where parked_at is not null"
# вернуть в отправку после устранения причины
docker compose exec postgres psql -U postgres -d transfer_db \
  -c "update outbox_events set parked_at = null, attempts = 0 where id = '<id>'"
```

Очистка: раз в `app.outbox.cleanup.interval` (1 ч, первый проход через этот интервал после старта) удаляются события, отправленные раньше чем `retention` (7 дней) назад, партиями по `batch-size` (1000). Неотправленные и запаркованные строки не удаляются. Выключатель `app.outbox.cleanup.enabled` не зависит от `app.outbox.enabled`.

### Метрики transfer-service

`GET /actuator/prometheus`:

| Метрика (имя в Prometheus) | Что показывает |
|---|---|
| `transfer_pending_stuck` | `PENDING`, достигшие предела добивания |
| `outbox_pending` | события outbox, ожидающие публикации (без запаркованных); растёт, когда публикация отстаёт или выключена |
| `outbox_parked_total` | запаркованные события outbox |
| `outbox_cleaned_total` | удалённые отправленные события |

### Ручная проверка transfer-service

Нужны ключи (`./scripts/gen-keys.sh`) и запущенные Postgres и account-service; transfer-service запускается из IDE (в `.env` заданы `JWT_PUBLIC_KEY_PATH`) или `docker compose --profile apps up -d --build`. Пример для bash:

```bash
reg() { curl -s -X POST localhost:8081/auth/register -H 'Content-Type: application/json' \
  -d "{\"email\":\"$1\",\"password\":\"password123\",\"firstName\":\"Anna\",\"lastName\":\"Petrova\"}" | sed -E 's/.*"accessToken":"([^"]+)".*/\1/'; }
id()  { sed -E 's/.*"id":"([^"]+)".*/\1/'; }
A=$(reg a$RANDOM@example.com); B=$(reg b$RANDOM@example.com)
acc() { curl -s -X POST localhost:8081/accounts -H "Authorization: Bearer $1" -H 'Content-Type: application/json' -d '{"currency":"RUB"}' | id; }
FROM=$(acc $A); TO=$(acc $B)
curl -s -X POST localhost:8081/accounts/$FROM/deposits -H "Authorization: Bearer $A" -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: dep-1' -d '{"amount":100}'

# 1) перевод: 201, COMPLETED
curl -i -X POST localhost:8082/transfers -H "Authorization: Bearer $A" -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: k-1' -d "{\"fromAccountId\":\"$FROM\",\"toAccountId\":\"$TO\",\"amount\":10,\"currency\":\"RUB\"}"
# 2) тот же ключ и тело: 200 и тот же id; другая сумма с тем же ключом: 409 IDEMPOTENCY_KEY_REUSED
# 3) GET /transfers/<id> с токеном B: 403 FORBIDDEN; с токеном A: 200; случайный UUID: 404
# 4) недостаточно средств (amount 1000000): 201 и status FAILED, failureReason INSUFFICIENT_FUNDS
# 5) остановите account-service и отправьте новый перевод: 202 и PENDING; запустите account-service снова:
#    в течение min-age + interval (около 1,5 минут) статус станет COMPLETED, это видно по GET
```

### Ручная проверка outbox и Kafka

Нужны Postgres, Kafka и account-service (см. выше) и запущенный transfer-service; сделайте перевод из предыдущего чек-листа. Команды для Compose:

```bash
# события в outbox: у свежего перевода published_at заполняется примерно через секунду
docker compose exec postgres psql -U postgres -d transfer_db \
  -c "select type, created_at, published_at from outbox_events order by created_at desc limit 5"

# что лежит в топике: ключ = id перевода, заголовки event-type и event-id, значение = JSON события
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic transfers.events.v1 --from-beginning --timeout-ms 10000 \
  --property print.key=true --property print.headers=true
```

1. Успешный перевод: в топике `TransferCompleted` с `toOwnerId` (владелец счёта получателя); перевод с `amount` больше баланса: `TransferFailed` с `reason` `INSUFFICIENT_FUNDS`.
2. Повтор запроса с тем же `Idempotency-Key` (ответ 200) и повторный `GET` новых событий не создают: событие одно на перевод.
3. Перевод в `PENDING` (account-service остановлен, ответ 202) события не создаёт; оно появится, когда фоновое добивание доведёт перевод до `COMPLETED` или `FAILED`.
4. Kafka недоступна: `docker compose stop kafka`, сделайте перевод: ответ 201, в `outbox_events` у события `published_at` пустой, в логе transfer-service примерно раз в секунду предупреждение `Outbox event ... not sent`. Затем `docker compose start kafka`: через несколько секунд `published_at` заполняется, событие появляется в топике. Если транспорт Kafka недоступен при старте transfer-service, запуск может ждать создания топика до 30 секунд, затем сервис продолжает работу (в этом случае ошибка создания топика попадёт в лог).
5. `OUTBOX_ENABLED=false` (в `.env` или окружении сервиса) и перезапуск: переводы работают, события копятся в `outbox_events`; после возврата к `true` уходят все накопленные.

Повторная доставка одного `event-id` допустима (at-least-once), поэтому потребитель обязан отбрасывать дубли по `eventId` из тела события (так делает notification-service). Отправленные строки `outbox_events` удаляются очисткой по сроку хранения.

## notification-service

Читает события переводов из топика `transfers.events.v1` и создаёт уведомления, затем «отправляет» их через заменяемый канал. Публичное API одно: `GET /notifications?page=&size=` с `Authorization: Bearer` (проверка по открытому ключу `JWT_PUBLIC_KEY_PATH`, как в transfer-service): свои уведомления, новые сверху, поля `id`, `type`, `message`, `createdAt`; отметки «прочитано» нет. Кроме него: `/actuator/health`, `/actuator/prometheus` и внутреннее `/internal/**`, порт 8083. Топик `transfers.events.v1` (3 партиции) объявляют и transfer-service, и notification-service: кто стартовал первым, тот и создаёт.

- **Кому и что.** `TransferCompleted`: владельцу счёта зачисления (`toOwnerId`): «Вам поступил перевод {сумма}»; если `toOwnerId` нет (событие старого формата), этого уведомления нет. Отправителю (`initiatorId`) об успехе приходит `TRANSFER_SENT`: «Перевод {сумма} выполнен», а при ненулевой комиссии «…, комиссия {комиссия}». Если отправитель и получатель один пользователь (перевод между своими счетами), уведомление одно, как отправителю. `TransferFailed`: инициатору перевода: «Перевод {сумма} не выполнен: {причина}» (причина по-русски; незнакомый код заменяется на «банк отклонил перевод»). Суммы выводятся как в веб-клиенте: «1 234,50 ₽».
- **Возврат.** `TransferReversed`: получателю исходного перевода (`toOwnerId`), у которого сумма списана, и отправителю (`initiatorId`), к которому вернулись деньги; оба уведомления типа `TRANSFER_REVERSED`. Без `toOwnerId` уведомление получает только отправитель. Выкатывайте notification-service раньше transfer-service: старый потребитель отправит неизвестный тип в DLT.
- **Дубли.** На одно событие не больше одного уведомления на пользователя (успешный перевод даёт два: получателю и отправителю): `UNIQUE (source_event_id, user_id)` и `INSERT ... ON CONFLICT DO NOTHING`. Повторная доставка того же `eventId` ничего не меняет.
- **Ошибки.** Битое или неизвестное сообщение (нет заголовка `event-type`, невалидный JSON, нет обязательных полей) сразу уходит в `transfers.events.v1.DLT`. Остальные ошибки (например, недоступна БД) повторяются: 10 повторов с паузами 1, 2, 4, 8, 16 с и пять по 30 с (всего 181 с плюс время попыток), затем сообщение тоже уходит в DLT. Пока идут повторы, партиция стоит: так сохраняется порядок событий одного перевода.
- **Отправка.** Dispatcher раз в секунду захватывает до 100 уведомлений (`NEW`, срок которых наступил, и `SENDING` с истёкшей арендой), ставит им `SENDING` на `lease` (2 мин), вызывает `NotificationChannel` вне транзакции и записывает итог каждого: `SENT` (и `sent_at`) либо повтор. Канал по умолчанию пишет строку в лог. Доставка at-least-once: после падения посреди отправки уведомление может уйти повторно.
- **Повторы отправки.** Всего 5 попыток с паузами 10, 20, 40 и 80 с, затем `FAILED`; причина в `last_error`. Параметры: `app.dispatch.retry.*`.
- **Выключатели** (переменные окружения; параметры повторов, интервала и размера партии лежат в `application.yml`):

| Переменная | По умолчанию | Что делает |
|---|---|---|
| `CONSUMER_ENABLED` | `true` | `false`: слушатель и создание топиков выключены, события остаются в Kafka и обработаются после включения |
| `DISPATCH_ENABLED` | `true` | `false`: уведомления копятся в `NEW` и уйдут после включения |
| `INTERNAL_API_TOKEN` | `internal_dev_token` | секрет заголовка `X-Internal-Token` для `/internal/**`, тот же, что у других сервисов; пустое значение останавливает старт |

При запуске из IDE notification-service не читает `.env`: свои значения задавайте переменными окружения.

### Ручная повторная отправка

| Метод и путь | Назначение | Ответы |
|---|---|---|
| `POST /internal/notifications/{id}/retry` | вернуть `FAILED` в очередь | 200 `{id, status}`; 404 `NOTIFICATION_NOT_FOUND`; 409 `NOTIFICATION_NOT_FAILED` |
| `POST /internal/notifications/retry-failed?limit=100` | вернуть до `limit` (1..1000) самых старых `FAILED` | 200 `{requeued}`; 400 `INVALID_LIMIT` |

Нужен заголовок `X-Internal-Token`, без него 401 `UNAUTHORIZED`. Счётчик попыток начинается заново, отправку выполняет ближайший проход dispatcher.

### Метрики notification-service

`GET /actuator/prometheus`:

| Метрика (имя в Prometheus) | Что показывает |
|---|---|
| `notification_consumer_dlt_total{reason="parse"}` | дефектные сообщения, ушедшие в DLT |
| `notification_consumer_dlt_total{reason="exhausted"}` | остальные ушедшие в DLT, обычно после повторов |
| `notification_dispatch_result_total{status="sent"}` | отправленные уведомления |
| `notification_dispatch_result_total{status="failed"}` | окончательно неотправленные (`FAILED`) |

Об отправке в DLT пишется ERROR с топиком, партицией, смещением, ключом и классом исключения, без тела сообщения.

### Ручная проверка notification-service

Нужны Postgres, Kafka, account-service и transfer-service, запущенные как в предыдущих чек-листах (`docker compose --profile apps up -d --build`), и один перевод. Команды для Compose:

```bash
# уведомления: после перевода появляется строка, через секунду статус SENT и заполненный sent_at
docker compose exec postgres psql -U postgres -d notification_db \
  -c "select type, message, status, created_at, sent_at from notifications order by created_at desc limit 5"

# строка «отправки» в логе
docker compose logs --tail 20 notification-service

# что попало в DLT: сообщение без заголовков (ключ:значение), потребитель отправит его в DLT без повторов
echo 'bad-key:не json' | docker compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh \
  --bootstrap-server localhost:9092 --topic transfers.events.v1 --property parse.key=true --property key.separator=:
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic transfers.events.v1.DLT --from-beginning --timeout-ms 10000 \
  --property print.key=true --property print.headers=true
```

1. Успешный перевод: в `notifications` одна строка `TRANSFER_COMPLETED` для владельца счёта получателя, текст «Вам поступил перевод …», статус `SENT`; в логе сервиса строка с получателем и текстом.
2. Перевод с суммой больше баланса: строка `TRANSFER_FAILED` для инициатора, «… не выполнен: недостаточно средств».
3. Повтор: запрос с тем же `Idempotency-Key` и повторное чтение топика (`--from-beginning`) новых уведомлений не создают; число строк равно числу событий. Дубль можно получить и вручную: сбросить смещения группы (`kafka-consumer-groups.sh --group notification-service --reset-offsets --to-earliest --topic transfers.events.v1 --execute` при остановленном notification-service) и запустить сервис снова: строк не прибавится.
4. Битое сообщение (команда выше): оно появляется в `transfers.events.v1.DLT`, в логе сервиса видна запись об ошибке, обработка следующих событий продолжается.
5. Остановка и запуск: `docker compose stop notification-service`, сделайте перевод, затем `docker compose start notification-service`: уведомление появится после старта (события за простой читаются с сохранённого смещения).
6. `CONSUMER_ENABLED=false` (в `.env`) и пересоздание контейнера (`docker compose --profile apps up -d notification-service`): сервис живёт, но новых уведомлений нет; после возврата к `true` создаются все накопленные. Так же `DISPATCH_ENABLED=false`: строки остаются в `NEW`.
7. Повторная отправка: заглушка канала не отказывает, поэтому переведите строку в `FAILED` вручную и верните через API (токен тот, что в `.env`, по умолчанию `internal_dev_token`):

```bash
ID=$(docker compose exec -T postgres psql -U postgres -d notification_db -Atc \
  "select id from notifications order by created_at desc limit 1")
docker compose exec postgres psql -U postgres -d notification_db \
  -c "update notifications set status = 'FAILED', sent_at = null where id = '$ID'"
curl -i -X POST localhost:8083/internal/notifications/$ID/retry -H 'X-Internal-Token: internal_dev_token'
```

   Ответ 200 и `NEW`, через секунду статус снова `SENT`; повторный вызов даёт 409, вызов без заголовка 401.
8. Метрики: после битого сообщения из пункта 4 `curl -s localhost:8083/actuator/prometheus | grep notification_` показывает рост `reason="parse"`.

Известные ограничения: канал это заглушка; реальному провайдеру понадобится защита от повторной отправки; сообщения в DLT разбираются вручную. Причины решений: `docs/decisions.md`, пункты 46–60.

## payment-assistant

Помощник поддержки: по `transferId` отвечает, что случилось с переводом, одним кодом из таблицы (14 кодов), объяснением и доказательствами. Только читает данные и ничего не меняет. Отдельный проект на Spring Boot 4.2 и Spring AI 2.1, в корневой `pom.xml` не входит; порт 8084 на `127.0.0.1`, своей аутентификации нет. Модель `qwen3.5:9b` в Ollama. Устройство, запуск, схема, коды, результаты evals и ограничения: [`payment-assistant/README.md`](payment-assistant/README.md).

- **Доступ к ядру.** Только `GET /internal/diagnostics/**` с заголовком `X-Diagnostics-Token` (`DIAGNOSTICS_API_TOKEN`, по умолчанию `diagnostics_dev_token`, один на три сервиса). Токен не открывает ничего другого, а `INTERNAL_API_TOKEN` не открывает диагностику. Пустое значение или совпадение с `INTERNAL_API_TOKEN` останавливает старт сервиса. В ответах диагностики нет ключей идемпотентности, id пользователей, payload событий, текста уведомлений и остатков.

| Сервис | Эндпоинт диагностики |
|---|---|
| transfer-service | `GET /internal/diagnostics/transfers/{id}`: перевод и его события outbox |
| account-service | `GET /internal/diagnostics/transfers/{transferId}/ledger`: журналы `TRANSFER` и `REVERSAL` с записями |
| notification-service | `GET /internal/diagnostics/notifications?sourceEventId=`: уведомления по событию: от 0 до 2 элементов (пустой список, если их нет) |

- **Эндпоинты ассистента.** `POST /diagnoses {"transferId": "..."}` (200 с диагнозом, 404 если перевода нет, 503 если Ollama недоступна, 504 по таймауту) и MCP на `/mcp` (три инструмента только на чтение; `.vscode/mcp.json` уже указывает на него).
- **Запуск.** Ядро работает, Ollama запущена с `OLLAMA_FLASH_ATTENTION=1` и `OLLAMA_KV_CACHE_TYPE=q8_0` (подробности и причина в README ассистента), затем `mvn -f payment-assistant/pom.xml spring-boot:run`. В Compose ассистента нет.
- **Проверка.** `mvn -f payment-assistant/pom.xml verify` (CI запускает отдельным шагом; Ollama и Docker не нужны). Прогон evals моделью: `mvn -f payment-assistant/pom.xml test -Peval`.
- **Известные пределы.** Отказ в возврате в данных не виден; для `REVERSED` проверяется только событие возврата; уведомление без `toOwnerId` не отличить от потерянного; у старых переводов (события outbox удаляются через 7 дней) диагноз `INSUFFICIENT_DATA`. Коды можно вычислить правилами без модели: таблица служит эталоном для оценки агента. Причины решений: пункты 108–115.

## events-contract

Модуль без зависимостей и логики: записи событий (`TransferCompletedEvent`, `TransferFailedEvent`, `TransferReversedEvent`),
имена топиков (`Topics`) и типы событий (`EventTypes`). Его подключают сервис-отправитель и сервис-получатель,
поэтому они всегда одинаково понимают формат сообщения.
`TransferCompletedEvent` содержит необязательное поле `toOwnerId` (владелец счёта получателя, чтобы его можно было уведомить); `TransferFailedEvent` владельцев не содержит, потому что account-service при отказе их не возвращает. Уведомление об отказе получает инициатор (`initiatorId`).

`TransferReversedEvent` (возврат перевода): `eventId, transferId, initiatorId, fromAccountId, toAccountId, amount, fee, currency, occurredAt` и необязательный `toOwnerId`; топик тот же, `event-type: TransferReversed`.

Правила развития контракта:
- добавлять только необязательные поля, существующие не переименовывать и не удалять;
- несовместимое изменение — это новый топик (`transfers.events.v2`) и параллельная поддержка старого;
- в модуль не добавлять Spring, JPA и бизнес-логику.

## Мониторинг

Prometheus, алерты и Grafana запускаются профилем `monitoring`:

```bash
docker compose --profile apps --profile monitoring up -d --build
```

- Дашборд: http://localhost:3000, пользователь `admin`, пароль `grafana_dev_password` (переменная `GRAFANA_ADMIN_PASSWORD`). Открывается сразу «Transfers: обзор», настраивать ничего не нужно.
- Цели сбора: http://localhost:9090/targets, все три должны быть `UP`.
- Алерты: http://localhost:9090/alerts. Alertmanager не подключён, наружу ничего не отправляется.
- Метрики собираются **только с сервисов в контейнерах** (по именам в сети Compose). Сервисы, запущенные из IDE или через Maven, не собираются, а соответствующий алерт `ServiceDown` срабатывает.
- Порты 9090 и 3000 открыты только на `127.0.0.1`. Метрики хранятся 2 дня в томе `prometheusdata`.
- Остановить только мониторинг: `docker compose stop prometheus grafana` (`down` с профилем удаляет и инфраструктуру).
- Правки дашборда в интерфейсе Grafana не сохраняются: он берётся из `docker/monitoring/grafana/dashboards/transfers.json`.
- Если контейнер `grafana` перезапускается из-за нехватки памяти (`docker stats`, `docker compose ps`), задайте в `.env` `GRAFANA_MEM_LIMIT=768m` и повторите `up -d`.

### Что на дашборде

Запросы в секунду, доля 5xx, p95 и p99 по сервисам; пул Hikari (занятые соединения и ожидающие потоки); память JVM и паузы GC; очередь `outbox_pending`, запаркованные и удалённые события, зависшие `PENDING`; итоги отправки уведомлений, DLT и отставание потребителя Kafka; сверка ledger (расхождения, время с последнего успеха, длительность проверок); кэш баланса (доля попаданий, ошибки Redis, чтения и записи по итогу).

Ряд «Комиссии и возвраты (account-service)»: комиссии и возвраты за 5 минут (`ledger_fees_total`, `ledger_reversals_total`).

Панели задержек и долей строятся по недавним запросам: без трафика они пустые. После единичного перевода на графике появляется лишь короткий отрезок.

### Гистограммы

Длительность HTTP-запросов отдаётся гистограммой (`http_server_requests_seconds_bucket`). Пример p95 по сервисам:

```promql
histogram_quantile(0.95, sum by (job, le) (rate(http_server_requests_seconds_bucket{uri!~"/actuator.*"}[5m])))
```

### Алерты

| Алерт | Когда срабатывает |
|---|---|
| `ServiceDown` | метрики сервиса не собираются дольше минуты |
| `HighHttpErrorRate` | больше 5% ответов 5xx за 5 минут (при 20+ запросах), 2 минуты подряд |
| `HighHttpLatencyP95` | p95 больше 1 с за 5 минут (при 20+ запросах), 5 минут подряд |
| `HikariPendingConnections` | потоки ждут соединение пула дольше 2 минут |
| `NotificationDltGrowing` | за 5 минут появились сообщения в DLT |
| `OutboxEventsParked` | за 15 минут запаркованы события outbox ([как вернуть](#запаркованные-события-и-очистка-outbox)) |
| `PendingTransfersStuck` | есть `PENDING`, исключённые из добивания, дольше минуты |
| `NotificationDispatchFailing` | за 5 минут уведомления переходили в `FAILED` |
| `LedgerMismatch` | сверка ledger нашла расхождения, дольше минуты ([что делать](#сверка-ledger)) |
| `LedgerReconciliationStale` | успешной сверки не было дольше 20 минут (выключена, зависла или падает) |
| `LedgerReconciliationFailing` | за 15 минут были проходы сверки, завершившиеся ошибкой |
| `NotificationConsumerLagNotDraining` | отставание потребителя Kafka выше 1000 записей все 10 минут подряд (5 минут для срабатывания); при срабатывании сохраните журналы до перезапуска ([шаг 7](docs/load-testing.md)) |

Алерты по счётчикам гаснут сами, когда прирост уходит из окна, даже если причина не устранена.

Проверить на деле:

```bash
docker compose stop notification-service    # через 1–2 минуты ServiceDown в состоянии firing
docker compose start notification-service   # алерт гаснет после следующего сбора метрик
```

### Проверка правил

Конфигурация лежит в `docker/monitoring/prometheus/`. Те же команды выполняет CI (в Git Bash на Windows перед ними нужно `MSYS_NO_PATHCONV=1`):

```bash
docker compose run --rm --no-deps --entrypoint promtool prometheus check config /etc/prometheus/prometheus.yml
docker compose run --rm --no-deps --entrypoint promtool prometheus test rules /etc/prometheus/alerts.test.yml
```

После изменения правил: `docker compose restart prometheus`.

## Нагрузочный тест

Сценарии k6 лежат в `load/`: переводы (в том числе одному «горячему» получателю), чтение баланса и истории, смешанная нагрузка. Сервисы должны уже работать в контейнерах:

```bash
docker compose --profile apps --profile monitoring up -d --build
docker compose run --rm k6 run transfers.js
# с передачей метрик k6 в Prometheus:
docker compose run --rm k6 run -o experimental-prometheus-rw transfers.js
```

Параметры, порядок замеров, подбор пула и `lock_timeout`, оговорки, результаты базового замера и замера после ledger, разбор узких мест: [docs/load-testing.md](docs/load-testing.md). Коротко: при пуле 10 и `lock_timeout` 5s замедления от ledger в замере не видно (оценить его точнее мешает разброс между сериями), пул 20 надёжного выигрыша не дал (хвост ожидания на `hot-recipient` в 3–4 раза хуже). Кэш баланса в Redis на сценарии `balance`: ≈ +53% запросов в секунду и p95 ниже на 33% (медианы 12 прогонов, разброс 10–20%, направление надёжно); на `transfers` с кэшем и без разницы за пределами шума (≈ ±15–30%) нет.

## Структура БД и миграции

Миграции Flyway лежат в каждом сервисе: `<service>/src/main/resources/db/migration/`.
Схемы баз создаёт скрипт `docker/postgres-init/00_init_databases.sh` (выполняется один раз на пустом томе).
Внешних ключей между базами нет, согласованность обеспечивает приложение.

### Двойная запись (ledger, account-service, V4)

Каждое пополнение и перевод пишут журнал с записями `DEBIT`/`CREDIT` в той же транзакции, что и изменение баланса:
пополнение — DEBIT системного `EXTERNAL_FUNDING` и CREDIT счёта клиента, перевод — DEBIT отправителя на `amount + fee`, CREDIT получателя на `amount` и, если комиссия больше нуля, CREDIT системного `FEES` на `fee` (миграция V5); возврат — отдельный журнал `REVERSAL` (V6) с точно обратными записями журнала исходного перевода, ссылка `reverses_journal_id` уникальна.
Баланс клиента равен Σ CREDIT − Σ DEBIT по его записям; `accounts.balance` остаётся материализованным значением, API не менялось.
База сама проверяет при commit, что в каждом журнале сумма DEBIT равна сумме CREDIT в каждой валюте, что валюта записи совпадает с валютой счёта и что таблицы только дополняются.
Миграция V4 переносит уже существующие проводки; если находит неполный перевод, она останавливается с ошибкой, и такие данные нужно разобрать вручную.

### Сверка ledger

Раз в 5 минут (`app.ledger.reconciliation.interval`; первый проход через интервал после старта) account-service сверяет ledger с материализованными данными. Сверка только читает и ничего не исправляет. Проверок четыре, каждая одним SQL-запросом, все в одном снимке (`REPEATABLE READ`, только чтение):

| Проверка (`check`) | Что считается расхождением |
|---|---|
| `balance` | `accounts.balance` не равен Σ CREDIT − Σ DEBIT записей этого счёта |
| `missing_entry` | у строки `account_transactions` нет записи ledger |
| `unbalanced_journal` | журнал без записей или с разной суммой DEBIT и CREDIT в какой-либо валюте |
| `reversal` | журнал `REVERSAL` не ссылается на журнал `TRANSFER` или его записи не точно обратны записям исходного журнала |

Метрики: `ledger_reconciliation_mismatches{check}`, `ledger_reconciliation_last_success_seconds`, `ledger_reconciliation_runs_total{result}`, `ledger_reconciliation_duration_seconds_*{check}`. Проверить: `curl -s localhost:8081/actuator/prometheus | grep ledger_reconciliation`. Счётчики `ledger_fees_total` (переводы с комиссией больше нуля) и `ledger_reversals_total` (возвраты) растут после коммита: откат и повтор не считаются. Проверка `reversal` смотрит только account_db: статус перевода (`COMPLETED` или `REVERSED`) живёт в transfer_db, сверка его не сравнивает.

При расхождении в логе account-service появляется ERROR `Ledger reconciliation found ... mismatches` с числом расхождений по проверкам и первыми пятью идентификаторами (счета, проводки, журналы); остатков и идентификаторов пользователей там нет. Пока расхождение не устранено, строка повторяется каждый проход. Дальше разбирать вручную: для `balance` сравнить баланс счёта с суммой его записей, для `missing_entry` найти операцию по идентификатору проводки в `account_transactions` и `audit_log`, для `unbalanced_journal` посмотреть записи журнала в `ledger_entries`, для `reversal` сравнить записи журнала возврата с записями журнала исходного перевода (`reverses_journal_id`). Исправление (в том числе корректирующий журнал) обсуждается отдельно и автоматически не делается.

Выключить расписание: `LEDGER_RECONCILIATION_ENABLED=false` (метрики остаются, алерт `LedgerReconciliationStale` сработает через 20 минут).

### Кэш баланса (account-service, Redis)

Кэшируется только `GET /accounts/{id}/balance`; деньги из кэша не читаются. В значении владелец, валюта, баланс и `version` счёта; владелец проверяется и при попадании (чужой счёт: 403). После коммита пополнения и перевода записывается новое значение обоих счетов, а запись принимается, только если её `version` новее сохранённой (Lua-скрипт), поэтому читатель со старым значением из базы не затрёт новое. TTL (`app.balance-cache.ttl`, 30 с) ограничивает устаревание, если Redis был недоступен в момент записи: в этом случае клиент может видеть старый баланс до 30 с.

Недоступный Redis сервис не ломает: таймауты 200 мс, баланс читается из базы, ошибки не доходят до клиента и не откатывают операцию, `/actuator/health` от Redis не зависит. Выключить кэш: `BALANCE_CACHE_ENABLED=false` (при запуске из IDE адрес Redis задают `REDIS_HOST` и `REDIS_PORT`). Метрики: `balance_cache_requests_total{result=hit|miss|error}` и `balance_cache_writes_total{result=stored|stale|error}`, панели в строке «Кэш баланса» дашборда. Результаты замера с кэшем и без пока не внесены (решения 92–95, порядок замера в `docs/load-testing.md`).

## Статус

- [x] Каркас: Maven-модули, Dockerfile, Compose, миграции, проверка контекста на Testcontainers
- [x] account-service: счета, пополнение (идемпотентное), история, внутренний перевод, защита `/internal` общим секретом
- [x] JWT-аутентификация в account-service: регистрация, вход, RS256, владение счетами, `initiatorId` во внутреннем переводе
- [x] transfer-service: JWT по публичному ключу, идемпотентные переводы, вызов account-service с таймаутами и повтором, `GET /transfers/{id}`, фоновое добивание `PENDING`
- [x] transfer-service: outbox (событие в транзакции финализации), публикация в Kafka (`transfers.events.v1`), тесты на Testcontainers с Kafka
- [x] notification-service: потребитель событий, защита от дублей (`UNIQUE (source_event_id, user_id)`), повторы и DLT, dispatcher с заменяемым каналом, тесты на Testcontainers с Kafka
- [x] Доработки надёжности: видимость и повторы в notification-service, «парковка» и очистка outbox, предел добивания `PENDING`, точность суммы, `GET /accounts` (решения 57–68)
- [x] Ручная проверка доработок по чек-листам выше
- [x] OpenAPI и Swagger UI в account-service и transfer-service (решения 69–70)
- [x] Мониторинг: Prometheus, алерты, `outbox.pending` и дашборд Grafana (решения 71–77)
- [x] Ledger (решения 81–84) и сверка ledger с метриками, алертами и панелями (решения 85–88); `mvn verify` зелёный, замер после ledger проведён (решения 89–91)
- [x] Нагрузочный тест: сценарии k6 и базовый замер (решения 78–80)
- [x] Кэш баланса в Redis (решения 92–96): код, тесты, метрики и панели, `mvn verify` зелёный; замер чтения ≈ +53% запросов/с на `balance`, на записи (`transfers`) разницы за пределами шума нет (решение 97)
- [x] Сбой потребителя notification-service (2026-12-03, 2026-12-05): причина — ошибка Kafka 4.1.1 (KAFKA-19888), образ заменён на 4.1.2, добавлен алерт на неубывающее отставание (решения 98–99); в окне нагрузки 2026-12-20 на 4.1.2 сбой не повторился (решение 124)
- [x] Комиссии и возврат перевода (решения 100–107): комиссия отправителя сверху, возврат целиком в ledger и в transfer-service (`REVERSED`), событие и уведомление, проверка сверки `reversal`, счётчики и панели; `mvn verify` зелёный, замер записи без цены за пределами шума (`docs/load-testing.md`, решение 106)
- [x] payment-assistant (решения 108–115): диагностика в трёх сервисах, MCP-сервер, разбор моделью с проверкой ответа, 19 случаев evals, промпты v1 и v2 (по умолчанию v2); `mvn verify` обеих сборок зелёный; результаты прогонов и пределы в `payment-assistant/README.md`; ручная проверка MCP в Copilot agent mode пройдена
- [x] Стадия 1 «до локального фронта» (решения 116–124): refresh-токены, ограничение частоты на Redis, уведомление отправителю, `GET /notifications`, `GET /transfers`, `GET /accounts/lookup`, контрактные тесты событий, окно нагрузки (цифры в `docs/load-testing.md`)
- [x] Стадия 2 «локальный фронт» (решения 125–133): [веб-клиент](#веб-клиент), PWA, сквозные тесты Playwright, проверки клиента в CI

Возможные дальнейшие улучшения:

- Выписка за период с фильтрами и описание операции; поиск по описанию средствами Postgres (`tsvector`, GIN).
- Конвертация валют: котировка со сроком жизни, курсы из таблицы, позиции банка в ledger, баланс журнала по каждой валюте.
- Холд и подтверждение (резервирование суммы, затем capture или release).

Принятые решения: [docs/decisions.md](docs/decisions.md)

## Дальше

Работа ведётся по стадиям, подробная карта в [`AI_CONTEXT.md`, раздел 9](AI_CONTEXT.md#9-дорожная-карта).

1. **До локального фронта:** сделано (refresh-токены, ограничение частоты, список переводов, уведомления, поиск получателя).
2. **Локальный фронт:** сделано (веб-приложение на React и TypeScript, PWA, работает с локальным бэкендом).
3. **Подготовка к размещению и размещение:** обратный прокси, секреты, резервные копии, затем показ наружу. Возможно, хватит показа с компьютера автора.
4. **После размещения:** сквозная трассировка и опциональные задачи.

Ассистент и модель в облаке не размещаются.
