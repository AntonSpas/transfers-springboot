package io.moneyflow.account.transaction;

import io.moneyflow.account.auth.CurrentUser;
import io.moneyflow.account.common.ApiError;
import io.moneyflow.account.common.PageResponse;
import io.moneyflow.account.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/accounts/{accountId}/transactions")
@Tag(name = "История операций", description = "Проводки по своему счёту")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
@ApiResponse(responseCode = "401", description = "UNAUTHORIZED: нет токена, он неверен или истёк",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class TransactionController {

    private static final int MAX_PAGE_SIZE = 100;

    private final TransactionService service;

    public TransactionController(TransactionService service) {
        this.service = service;
    }

    /**
     * Pageable намеренно не принимаем напрямую: через него клиент мог бы передать sort,
     * который наложился бы на фиксированный порядок «новые сверху». Параметры page и size
     * приводятся к допустимым границам, а не отклоняются: page >= 0, 1 <= size <= 100.
     * История доступна только владельцу счёта (пользователь берётся из токена).
     */
    @Operation(summary = "Проводки счёта, новые сверху",
            description = "page начинается с 0, size от 1 до 100; значения вне границ приводятся к ним.")
    @ApiResponse(responseCode = "200", description = "Страница проводок")
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: счёт принадлежит другому пользователю",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ACCOUNT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping
    public PageResponse<TransactionResponse> history(@AuthenticationPrincipal Jwt jwt,
                                                     @PathVariable UUID accountId,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "20") int size) {
        PageRequest pageRequest = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        return PageResponse.from(
                service.getHistory(accountId, CurrentUser.id(jwt), pageRequest), TransactionResponse::from);
    }
}
