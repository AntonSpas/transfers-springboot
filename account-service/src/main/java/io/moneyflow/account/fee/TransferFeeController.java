package io.moneyflow.account.fee;

import io.moneyflow.account.auth.CurrentUser;
import io.moneyflow.account.common.ApiError;
import io.moneyflow.account.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.UUID;

/** Комиссия перевода до отправки. Путь под {@code /accounts}: валюта и права берутся у счёта списания. */
@RestController
@RequestMapping("/accounts")
@Tag(name = "Комиссия", description = "Расчёт комиссии перевода до отправки")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
@ApiResponse(responseCode = "401", description = "UNAUTHORIZED: нет токена, он неверен или истёк",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class TransferFeeController {

    private final TransferFeeQueryService service;

    public TransferFeeController(TransferFeeQueryService service) {
        this.service = service;
    }

    @Operation(summary = "Рассчитать комиссию перевода со своего счёта",
            description = "Та же формула, что при переводе. Баланс не проверяется и ничего не списывается.")
    @ApiResponse(responseCode = "200", description = "Комиссия и сумма к списанию")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: сумма не задана или не положительна; BAD_REQUEST: не число",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: счёт принадлежит другому пользователю",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ACCOUNT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "INVALID_AMOUNT_PRECISION: знаков после запятой больше, чем у валюты",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping("/{id}/transfer-fee")
    public ResponseEntity<TransferFeeResponse> preview(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @Parameter(description = "Сумма перевода, например 100.50", required = true)
            @RequestParam(required = false) BigDecimal amount) {
        return ResponseEntity.ok(service.preview(id, CurrentUser.id(jwt), amount));
    }
}
