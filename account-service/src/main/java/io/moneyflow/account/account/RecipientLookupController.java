package io.moneyflow.account.account;

import io.moneyflow.account.auth.PublicNames;
import io.moneyflow.account.auth.CurrentUser;
import io.moneyflow.account.common.ApiError;
import io.moneyflow.account.config.OpenApiConfig;
import io.moneyflow.account.ratelimit.RateLimitProperties;
import io.moneyflow.account.ratelimit.RateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Поиск счёта получателя по почте. Этот эндпоинт по построению отвечает на вопрос «есть ли у этой почты счёт в этой
 * валюте», поэтому он только с токеном, строго ограничен по частоте (правило {@code lookup}, считаются все запросы,
 * в том числе неудачные) и кроме id счёта, валюты и сокращённого
 * имени владельца ничего не отдаёт.
 */
@RestController
@RequestMapping("/accounts/lookup")
@Tag(name = "Поиск получателя", description = "Счёт получателя по почте и валюте")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
@ApiResponse(responseCode = "401", description = "UNAUTHORIZED: нет токена, он неверен или истёк",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class RecipientLookupController {

    private final RecipientLookupService service;
    private final RateLimiter rateLimiter;
    private final RateLimitProperties rateLimits;

    private final PublicNames names;

    public RecipientLookupController(RecipientLookupService service, RateLimiter rateLimiter,
                                     RateLimitProperties rateLimits, PublicNames names) {
        this.names = names;
        this.service = service;
        this.rateLimiter = rateLimiter;
        this.rateLimits = rateLimits;
    }

    @Operation(summary = "Найти счёт получателя по почте и валюте",
            description = "Возвращает id счёта, валюту и имя владельца в виде «Анна П.» (null, если имени нет). "
                    + "Если у пользователя несколько счетов в этой валюте, "
                    + "возвращается самый старый. Ответ для почты, которой нет в системе, и для почты без счёта в этой "
                    + "валюте один и тот же (404 RECIPIENT_NOT_FOUND). Частота ограничена на пользователя: по умолчанию "
                    + "20 запросов за 10 минут, считаются и неудачные.")
    @ApiResponse(responseCode = "200", description = "Счёт найден")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: почта или валюта неверного вида",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "RECIPIENT_NOT_FOUND: нет такой почты или нет счёта в этой валюте",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "429", description = "RATE_LIMITED: слишком много поисков, повторите через Retry-After секунд",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping
    public ResponseEntity<RecipientLookupResponse> lookup(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(description = "Почта получателя, без учёта регистра", required = true)
            @RequestParam(required = false) String email,
            @Parameter(description = "Код валюты из трёх заглавных букв, например USD", required = true)
            @RequestParam(required = false) String currency) {
        // Лимит раньше всего остального, и считается каждый запрос: перебор почт упирается в него, а не в проверки
        rateLimiter.require("lookup", CurrentUser.id(jwt).toString(), rateLimits.lookup());
        Account account = service.find(email, currency).orElseThrow(RecipientNotFoundException::new);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(RecipientLookupResponse.from(account, names.of(account.getOwnerId())));
    }
}
