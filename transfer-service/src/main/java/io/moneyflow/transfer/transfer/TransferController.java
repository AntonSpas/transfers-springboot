package io.moneyflow.transfer.transfer;

import io.moneyflow.transfer.common.ApiError;
import io.moneyflow.transfer.common.CurrentUser;
import io.moneyflow.transfer.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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
import org.springframework.web.bind.annotation.RestController;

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

    private final TransferService service;

    public TransferController(TransferService service) {
        this.service = service;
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

        CreateTransferResult result = service.create(CurrentUser.id(jwt), idempotencyKey, request);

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

    private static void requireValidKey(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new InvalidIdempotencyKeyException();
        }
    }
}
