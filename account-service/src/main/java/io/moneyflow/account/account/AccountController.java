package io.moneyflow.account.account;

import io.moneyflow.account.auth.CurrentUser;
import io.moneyflow.account.cache.BalanceQueryService;
import io.moneyflow.account.common.ApiError;
import io.moneyflow.account.config.OpenApiConfig;
import io.moneyflow.account.transaction.TransactionResponse;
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
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/accounts")
@Tag(name = "Счета", description = "Счета и пополнения текущего пользователя")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
@ApiResponse(responseCode = "401", description = "UNAUTHORIZED: нет токена, он неверен или истёк",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class AccountController {

    private final AccountService service;
    private final BalanceQueryService balances;

    public AccountController(AccountService service, BalanceQueryService balances) {
        this.service = service;
        this.balances = balances;
    }

    /** Владелец нового счёта — пользователь из токена. */
    @Operation(summary = "Открыть счёт")
    @ApiResponse(responseCode = "201", description = "Счёт открыт; адрес в заголовке Location")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "CURRENCY_NOT_SUPPORTED или OWNER_NOT_FOUND (пользователя из токена нет)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping
    public ResponseEntity<AccountResponse> create(@AuthenticationPrincipal Jwt jwt,
                                                  @Valid @RequestBody CreateAccountRequest request) {
        Account account = service.createAccount(CurrentUser.id(jwt), request.currency());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(account.getId()).toUri();
        return ResponseEntity.created(location).body(AccountResponse.from(account));
    }

    /** Счета пользователя из токена, по порядку валют; без пагинации. */
    @Operation(summary = "Список своих счетов")
    @ApiResponse(responseCode = "200", description = "По валюте, времени открытия и id; может быть пустым")
    @GetMapping
    public List<AccountResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return service.getOwnedAccounts(CurrentUser.id(jwt)).stream()
                .map(AccountResponse::from)
                .toList();
    }

    @Operation(summary = "Счёт по id")
    @ApiResponse(responseCode = "200", description = "Счёт")
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: счёт принадлежит другому пользователю",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ACCOUNT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping("/{id}")
    public AccountResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return AccountResponse.from(service.getOwnedAccount(id, CurrentUser.id(jwt)));
    }

    @Operation(summary = "Баланс счёта", description = "Может отдаваться из кэша (Redis); после пополнения и перевода значение обновляется сразу после коммита, предел устаревания при недоступном Redis — TTL (по умолчанию 30 с).")
    @ApiResponse(responseCode = "200", description = "Баланс")
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: счёт принадлежит другому пользователю",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ACCOUNT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping("/{id}/balance")
    public BalanceResponse balance(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return balances.getBalance(id, CurrentUser.id(jwt));
    }

    /**
     * Заголовок Idempotency-Key обязателен: повтор с тем же ключом (например, после таймаута клиента)
     * не пополнит счёт второй раз. 201 — пополнение выполнено сейчас, 200 — повтор, возвращена сохранённая проводка.
     */
    @Operation(summary = "Пополнить счёт (идемпотентно)")
    @ApiResponse(responseCode = "201", description = "Пополнение выполнено")
    @ApiResponse(responseCode = "200", description = "Повтор с тем же Idempotency-Key: возвращена сохранённая проводка")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED, INVALID_IDEMPOTENCY_KEY или BAD_REQUEST (нет заголовка)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: счёт принадлежит другому пользователю",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ACCOUNT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_REUSED: тот же ключ с другой суммой",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "INVALID_AMOUNT_PRECISION: знаков после запятой больше, чем у валюты",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "503", description = "RESOURCE_BUSY или CONCURRENT_MODIFICATION: повторите с тем же ключом",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping("/{id}/deposits")
    public ResponseEntity<TransactionResponse> deposit(@AuthenticationPrincipal Jwt jwt,
                                                       @PathVariable UUID id,
                                                       @Parameter(description = "Ключ идемпотентности, 1–100 символов: свой на каждое новое пополнение")
                                                       @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                       @Valid @RequestBody DepositRequest request) {
        DepositResult result = service.depositByUser(id, CurrentUser.id(jwt), request.amount(), idempotencyKey);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(TransactionResponse.from(result.transaction()));
    }
}
