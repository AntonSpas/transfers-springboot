package io.moneyflow.transfer.transfer;

import io.moneyflow.transfer.common.ApiError;
import io.moneyflow.transfer.common.CurrentUser;
import io.moneyflow.transfer.common.PageResponse;
import io.moneyflow.transfer.config.OpenApiConfig;
import io.moneyflow.transfer.ratelimit.RateLimitProperties;
import io.moneyflow.transfer.ratelimit.RateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

/** Публичное API переводов. Инициатор это {@code sub} токена, в теле запроса его нет. */
@RestController
@RequestMapping("/transfers")
@Tag(name = "Переводы", description = "Создание перевода и его статус")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
@ApiResponse(responseCode = "401", description = "UNAUTHORIZED: нет токена, он неверен или истёк",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class TransferController {

    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    static final int MAX_IDEMPOTENCY_KEY_LENGTH = 100;
    static final int MAX_PAGE_SIZE = 100;

    private final TransferService service;
    private final TransferReversalService reversalService;
    private final RateLimiter rateLimiter;
    private final RateLimitProperties rateLimits;

    public TransferController(TransferService service, TransferReversalService reversalService,
                              RateLimiter rateLimiter, RateLimitProperties rateLimits) {
        this.service = service;
        this.reversalService = reversalService;
        this.rateLimiter = rateLimiter;
        this.rateLimits = rateLimits;
    }

    @Operation(summary = "Создать перевод (идемпотентно)",
            description = "Отказ по бизнес-правилу (например, недостаточно средств) это не ошибка HTTP: "
                    + "перевод возвращается со статусом FAILED и failureReason. "
                    + "После 202 или 503 повторите запрос с тем же ключом и телом.")
    @ApiResponse(responseCode = "201", description = "Перевод создан и получил итоговый статус: COMPLETED или FAILED")
    @ApiResponse(responseCode = "200", description = "Повтор с тем же ключом: тот же перевод")
    @ApiResponse(responseCode = "202", description = "account-service недоступен: перевод принят в статусе PENDING, его добьёт фоновая задача")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED или INVALID_IDEMPOTENCY_KEY",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_REUSED: тот же ключ с другими параметрами",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "SAME_ACCOUNT: счёт списания совпадает со счётом зачисления",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "429", description = "RATE_LIMITED: слишком много переводов от этого пользователя, "
            + "повторите через Retry-After секунд (повторы с тем же ключом тоже считаются)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "502", description = "UPSTREAM_ERROR: неожиданный ответ account-service, перевод остался PENDING",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "503", description = "RESOURCE_BUSY или CONCURRENT_MODIFICATION: повторите с тем же ключом",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping
    public ResponseEntity<TransferResponse> create(
            // required = false только для того, чтобы отсутствие заголовка дало свой код ошибки
            @Parameter(required = true,
                    description = "Ключ идемпотентности, 1–100 символов: свой на каждый новый перевод")
            @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateTransferRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        requireValidKey(idempotencyKey);
        UUID userId = CurrentUser.id(jwt);
        // Считаются и повторы с тем же ключом: клиент, который долбит повторами, тоже нагружает сервис.
        rateLimiter.require("transfer", userId.toString(), rateLimits.transfer());

        CreateTransferResult result = service.create(userId, idempotencyKey, request);

        HttpStatus status = switch (result.status()) {
            case CREATED -> HttpStatus.CREATED;
            case EXISTING -> HttpStatus.OK;
            case ACCEPTED -> HttpStatus.ACCEPTED;
        };
        return ResponseEntity.status(status).body(TransferResponse.from(result.transfer()));
    }

    @Operation(summary = "Перевод по id")
    @ApiResponse(responseCode = "200", description = "Перевод")
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: перевод другого пользователя",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "TRANSFER_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping("/{id}")
    public TransferResponse get(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return TransferResponse.from(service.get(id, CurrentUser.id(jwt)));
    }

    @Operation(summary = "Список своих переводов, новые сверху",
            description = "direction: outgoing (вы отправитель), incoming (зачислено на ваши счета) или all "
                    + "(по умолчанию; перевод между своими счетами показывается один раз, как исходящий). "
                    + "Входящие видны только в статусах COMPLETED и REVERSED, и только для переводов, проведённых "
                    + "после появления в базе владельца получателя: более ранние входящие здесь не показываются "
                    + "(их видно в истории операций счёта в account-service). Во входящем переводе отправитель виден "
                    + "только счётом списания (fromAccountId) и суммой; комиссию платит отправитель сверх суммы, "
                    + "поэтому fee и failureReason получателю не показываются (null). "
                    + "Фильтры: status (PENDING, COMPLETED, FAILED, REVERSED; входящих FAILED и PENDING нет), "
                    + "from (включительно) и to (исключительно), даты-время ISO-8601 в UTC по времени создания "
                    + "перевода. page начинается с 0, size от 1 до 100; значения вне границ приводятся к ним. "
                    + "Элемент исходящего перевода совпадает с ответом GET /transfers/{id} и содержит ещё direction.")
    @ApiResponse(responseCode = "200", description = "Страница переводов")
    @ApiResponse(responseCode = "400", description = "INVALID_LIST_PARAMETER (direction, from позже to) или "
            + "BAD_REQUEST (значение status, from или to не разобрать)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping
    public PageResponse<TransferListItem> list(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(description = "outgoing, incoming или all (по умолчанию)")
            @RequestParam(required = false) String direction,
            @RequestParam(required = false) TransferStatus status,
            @Parameter(description = "Создан не раньше (ISO-8601, например 2026-12-01T00:00:00Z)")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @Parameter(description = "Создан раньше (ISO-8601)")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        UUID userId = CurrentUser.id(jwt);
        TransferListDirection listDirection = TransferListDirection.parse(direction);
        if (from != null && to != null && !from.isBefore(to)) {
            throw new InvalidListParameterException("from must be before to");
        }
        // Pageable напрямую не принимаем: через него клиент мог бы передать свой sort
        return PageResponse.from(
                service.list(userId, listDirection, status, from, to, Math.max(page, 0),
                        Math.min(Math.max(size, 1), MAX_PAGE_SIZE)),
                t -> TransferListItem.from(t, roleOf(t, userId, listDirection)));
    }

    /**
     * Роль пользователя в строке. В {@code incoming} все строки входящие (в том числе перевод между своими счетами);
     * в {@code all} перевод между своими счетами показывается как исходящий.
     */
    private static TransferDirection roleOf(Transfer transfer, UUID userId, TransferListDirection requested) {
        if (requested == TransferListDirection.INCOMING) {
            return TransferDirection.INCOMING;
        }
        return transfer.getInitiatorId().equals(userId) ? TransferDirection.OUTGOING : TransferDirection.INCOMING;
    }

    @Operation(summary = "Вернуть перевод",
            description = "Возврат целиком, один раз, только своего перевода в статусе COMPLETED и в пределах окна "
                    + "app.reversal.window account-service. Получатель возвращает сумму, отправитель получает её вместе "
                    + "с комиссией. Повтор уже возвращённого перевода возвращает 200 без нового движения денег. "
                    + "После 503 повторите запрос.")
    @ApiResponse(responseCode = "201", description = "Перевод возвращён этим запросом (статус REVERSED)")
    @ApiResponse(responseCode = "200", description = "Перевод уже был возвращён: тот же результат")
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: перевод другого пользователя",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "TRANSFER_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "TRANSFER_NOT_REVERSIBLE (перевод не COMPLETED), "
            + "REVERSAL_INSUFFICIENT_FUNDS (у получателя уже нет денег) или REVERSAL_WINDOW_EXPIRED (окно прошло)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "502", description = "UPSTREAM_ERROR: неожиданный ответ account-service",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "503", description = "ACCOUNT_SERVICE_UNAVAILABLE, RESOURCE_BUSY или CONCURRENT_MODIFICATION: повторите запрос",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping("/{id}/reversal")
    public ResponseEntity<TransferResponse> reverse(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        ReversalResult result = reversalService.reverse(id, CurrentUser.id(jwt));
        HttpStatus status = result.performed() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(TransferResponse.from(result.transfer()));
    }

    private static void requireValidKey(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new InvalidIdempotencyKeyException();
        }
    }
}
