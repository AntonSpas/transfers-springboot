package io.moneyflow.account.auth;

import io.moneyflow.account.common.ApiError;
import io.moneyflow.account.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
@Tag(name = "Авторизация", description = "Регистрация, вход, обновление и выход (access-токен не нужен) и профиль")
public class AuthController {

    private final AuthService authService;
    private final RefreshCookies cookies;
    private final AuthRateLimits rateLimits;

    public AuthController(AuthService authService, RefreshCookies cookies, AuthRateLimits rateLimits) {
        this.authService = authService;
        this.cookies = cookies;
        this.rateLimits = rateLimits;
    }

    /** Регистрация и вход одним шагом: access-токен в теле, refresh-токен в cookie. */
    @Operation(summary = "Зарегистрироваться и получить access-токен")
    @ApiResponse(responseCode = "201", description = "Пользователь создан; refresh-токен выдан в HttpOnly cookie")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED, INVALID_PASSWORD или INVALID_NAME "
            + "(имя и фамилия разными алфавитами)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "EMAIL_ALREADY_REGISTERED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "429", description = "RATE_LIMITED: слишком много запросов, повторить через Retry-After секунд",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request,
                                                 HttpServletRequest httpRequest,
                                                 HttpServletResponse response) {
        rateLimits.register(httpRequest);
        AuthSession session = authService.register(request.email(), request.password(),
                request.firstName(), request.lastName());
        cookies.set(response, session.refreshToken());
        return ResponseEntity.status(HttpStatus.CREATED).body(session.response());
    }

    @Operation(summary = "Профиль текущего пользователя: почта, имя и фамилия")
    @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
    @ApiResponse(responseCode = "200", description = "Профиль")
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: нет токена, он неверен или истёк",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping("/me")
    public ResponseEntity<MeResponse> me(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(authService.me(CurrentUser.id(jwt)));
    }

    @Operation(summary = "Войти и получить access-токен")
    @ApiResponse(responseCode = "200", description = "Токен выдан; refresh-токен выдан в HttpOnly cookie")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "INVALID_CREDENTIALS: неизвестный email или неверный пароль",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "429", description = "RATE_LIMITED: слишком много запросов, повторить через Retry-After секунд",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest,
                              HttpServletResponse response) {
        rateLimits.login(httpRequest, request.email());
        AuthSession session = authService.login(request.email(), request.password());
        cookies.set(response, session.refreshToken());
        return session.response();
    }

    /**
     * Обновление по cookie. Каждый вызов выдаёт новый refresh-токен, а прежний перестаёт работать:
     * повторное предъявление использованного токена отзывает всю цепочку.
     */
    @Operation(summary = "Получить новый access-токен по refresh-токену из cookie")
    @ApiResponse(responseCode = "200", description = "Новый access-токен; в cookie новый refresh-токен")
    @ApiResponse(responseCode = "401", description = "INVALID_REFRESH_TOKEN: cookie нет, токен неизвестен, просрочен, "
            + "уже использован или отозван (cookie при этом удаляется)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "429", description = "RATE_LIMITED: слишком много запросов, повторить через Retry-After секунд",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping("/refresh")
    public AuthResponse refresh(HttpServletRequest request, HttpServletResponse response) {
        rateLimits.refresh(request);
        try {
            AuthSession session = authService.refresh(cookies.read(request));
            cookies.set(response, session.refreshToken());
            return session.response();
        } catch (InvalidRefreshTokenException e) {
            cookies.clear(response);
            throw e;
        }
    }

    /** Выход отзывает всю цепочку refresh-токенов; уже выданные access-токены живут до конца срока (15 минут). */
    @Operation(summary = "Выйти: отозвать refresh-токен и удалить cookie")
    @ApiResponse(responseCode = "204", description = "Готово; повторный выход и запрос без cookie тоже дают 204")
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        authService.logout(cookies.read(request));
        cookies.clear(response);
        return ResponseEntity.noContent().build();
    }
}
