/**
 * Файл создан командой `npm run api:generate` из web/openapi/transfer.json. Руками не править.
 * Отличия от схемы описаны в web/scripts/generate-api.mjs: денежные поля это string, а необязательные
 * и пустые поля перечислены явно.
 */

export interface paths {
    "/transfers": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * Список своих переводов, новые сверху
         * @description direction: outgoing (вы отправитель), incoming (зачислено на ваши счета) или all (по умолчанию; перевод между своими счетами показывается один раз, как исходящий). Входящие видны только в статусах COMPLETED и REVERSED, и только для переводов, проведённых после появления в базе владельца получателя: более ранние входящие здесь не показываются (их видно в истории операций счёта в account-service). Во входящем переводе отправитель виден только счётом списания (fromAccountId) и суммой; комиссию платит отправитель сверх суммы, поэтому fee и failureReason получателю не показываются (null). Фильтры: status (PENDING, COMPLETED, FAILED, REVERSED; входящих FAILED и PENDING нет), from (включительно) и to (исключительно), даты-время ISO-8601 в UTC по времени создания перевода. page начинается с 0, size от 1 до 100; значения вне границ приводятся к ним. Элемент исходящего перевода совпадает с ответом GET /transfers/{id} и содержит ещё direction.
         */
        get: operations["list"];
        put?: never;
        /**
         * Создать перевод (идемпотентно)
         * @description Отказ по бизнес-правилу (например, недостаточно средств) это не ошибка HTTP: перевод возвращается со статусом FAILED и failureReason. После 202 или 503 повторите запрос с тем же ключом и телом.
         */
        post: operations["create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/transfers/{id}/reversal": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Вернуть перевод
         * @description Возврат целиком, один раз, только своего перевода в статусе COMPLETED и в пределах окна app.reversal.window account-service. Получатель возвращает сумму, отправитель получает её вместе с комиссией. Повтор уже возвращённого перевода возвращает 200 без нового движения денег. После 503 повторите запрос.
         */
        post: operations["reverse"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/transfers/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /** Перевод по id */
        get: operations["get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        CreateTransferRequest: {
            /** Format: uuid */
            fromAccountId: string;
            /** Format: uuid */
            toAccountId: string;
            amount: string;
            currency: string;
        };
        ApiError: {
            /** Format: date-time */
            timestamp: string;
            /** Format: int32 */
            status: number;
            code: string;
            message: string;
            violations?: components["schemas"]["FieldViolation"][] | null;
        };
        FieldViolation: {
            field: string;
            message: string;
        };
        TransferResponse: {
            /** Format: uuid */
            id: string;
            /** Format: uuid */
            fromAccountId: string;
            /** Format: uuid */
            toAccountId: string;
            amount: string;
            fee?: string | null;
            currency: string;
            /** @enum {string} */
            status: "PENDING" | "COMPLETED" | "FAILED" | "REVERSED";
            failureReason?: string | null;
            /** Format: date-time */
            createdAt: string;
            /** Format: date-time */
            updatedAt: string;
            /** Format: date-time */
            reversedAt?: string | null;
            senderName?: string | null;
            recipientName?: string | null;
            /** Format: date-time */
            reversibleUntil?: string | null;
        };
        PageResponseTransferListItem: {
            content: components["schemas"]["TransferListItem"][];
            /** Format: int32 */
            page: number;
            /** Format: int32 */
            size: number;
            /** Format: int64 */
            totalElements: number;
            /** Format: int32 */
            totalPages: number;
        };
        TransferListItem: {
            /** Format: uuid */
            id: string;
            /** Format: uuid */
            fromAccountId: string;
            /** Format: uuid */
            toAccountId: string;
            amount: string;
            fee?: string | null;
            currency: string;
            /** @enum {string} */
            status: "PENDING" | "COMPLETED" | "FAILED" | "REVERSED";
            failureReason?: string | null;
            /** Format: date-time */
            createdAt: string;
            /** Format: date-time */
            updatedAt: string;
            /** Format: date-time */
            reversedAt?: string | null;
            senderName?: string | null;
            recipientName?: string | null;
            /** Format: date-time */
            reversibleUntil?: string | null;
            /** @enum {string} */
            direction: "OUTGOING" | "INCOMING";
        };
    };
    responses: never;
    parameters: never;
    requestBodies: never;
    headers: never;
    pathItems: never;
}
export type $defs = Record<string, never>;
export interface operations {
    list: {
        parameters: {
            query?: {
                /** @description outgoing, incoming или all (по умолчанию) */
                direction?: string;
                status?: "PENDING" | "COMPLETED" | "FAILED" | "REVERSED";
                /** @description Создан не раньше (ISO-8601, например 2026-12-01T00:00:00Z) */
                from?: string;
                /** @description Создан раньше (ISO-8601) */
                to?: string;
                page?: number;
                size?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Страница переводов */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["PageResponseTransferListItem"];
                };
            };
            /** @description INVALID_LIST_PARAMETER (direction, from позже to) или BAD_REQUEST (значение status, from или to не разобрать) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description UNAUTHORIZED: нет токена, он неверен или истёк */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
        };
    };
    create: {
        parameters: {
            query?: never;
            header: {
                /** @description Ключ идемпотентности, 1–100 символов: свой на каждый новый перевод */
                "Idempotency-Key": string;
            };
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CreateTransferRequest"];
            };
        };
        responses: {
            /** @description Повтор с тем же ключом: тот же перевод */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["TransferResponse"];
                };
            };
            /** @description Перевод создан и получил итоговый статус: COMPLETED или FAILED */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["TransferResponse"];
                };
            };
            /** @description account-service недоступен: перевод принят в статусе PENDING, его добьёт фоновая задача */
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["TransferResponse"];
                };
            };
            /** @description VALIDATION_FAILED или INVALID_IDEMPOTENCY_KEY */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description UNAUTHORIZED: нет токена, он неверен или истёк */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description IDEMPOTENCY_KEY_REUSED: тот же ключ с другими параметрами */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description SAME_ACCOUNT: счёт списания совпадает со счётом зачисления */
            422: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description RATE_LIMITED: слишком много переводов от этого пользователя, повторите через Retry-After секунд (повторы с тем же ключом тоже считаются) */
            429: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description UPSTREAM_ERROR: неожиданный ответ account-service, перевод остался PENDING */
            502: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description RESOURCE_BUSY или CONCURRENT_MODIFICATION: повторите с тем же ключом */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
        };
    };
    reverse: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Перевод уже был возвращён: тот же результат */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["TransferResponse"];
                };
            };
            /** @description Перевод возвращён этим запросом (статус REVERSED) */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["TransferResponse"];
                };
            };
            /** @description UNAUTHORIZED: нет токена, он неверен или истёк */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description FORBIDDEN: перевод другого пользователя */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description TRANSFER_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description TRANSFER_NOT_REVERSIBLE (перевод не COMPLETED), REVERSAL_INSUFFICIENT_FUNDS (у получателя уже нет денег) или REVERSAL_WINDOW_EXPIRED (окно прошло) */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description UPSTREAM_ERROR: неожиданный ответ account-service */
            502: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description ACCOUNT_SERVICE_UNAVAILABLE, RESOURCE_BUSY или CONCURRENT_MODIFICATION: повторите запрос */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
        };
    };
    get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Перевод */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["TransferResponse"];
                };
            };
            /** @description UNAUTHORIZED: нет токена, он неверен или истёк */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description FORBIDDEN: перевод другого пользователя */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
            /** @description TRANSFER_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiError"];
                };
            };
        };
    };
}
