# Схемы OpenAPI

`account.json` и `transfer.json` это схемы account-service (порт 8081) и transfer-service (порт 8082), снятые
с поднятого стенда. Из них командой `npm run api:generate` строятся типы в `src/api/generated/`.
У notification-service схемы нет (решение 119), его типы написаны вручную в `src/api/notifications.ts`.

Обновить схемы после изменения бэкенда (стенд поднят: `docker compose --profile apps up -d --build`):

```
curl -s http://localhost:8081/v3/api-docs -o openapi/account.json
curl -s http://localhost:8082/v3/api-docs -o openapi/transfer.json
npm run api:generate
```

Типы руками не правятся. Отличия от схем (деньги строками, список полей, которые могут быть null)
задаются в `scripts/generate-api.mjs`.
