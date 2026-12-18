package io.moneyflow.account.auth;

import io.moneyflow.account.common.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
@Tag(name = "Авторизация", description = "Регистрация, вход, обновление и выход; access-токен не нужен")
public class AuthController {

    private final AuthService authService;
    private final RefreshCookies cookies;

    public AuthController(AuthService authService, RefreshCookies cookies) {
        this.authService = authService;
        this.cookies = cookies;
    }

    /** Регистрация и вход одним шагом: access-токен в теле, refresh-токен в cookie. */
    @Operation(summary = "Зарегистрироваться и получить access-токен")
    @ApiResponse(responseCode = "201", description = "Пользователь создан; refresh-токен выдан в HttpOnly cookie")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED или INVALID_PASSWORD",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "EMAIL_ALREADY_REGISTERED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request,
                                                 HttpServletResponse response) {
        AuthSession session = authService.register(request.email(), request.password());
        cookies.set(response, session.refreshToken());
        return ResponseEntity.status(HttpStatus.CREATED).body(session.response());
    }

    @Operation(summary = "Войти и получить access-токен")
    @ApiResponse(responseCode = "200", description = "Токен выдан; refresh-токен выдан в HttpOnly cookie")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "INVALID_CREDENTIALS: неизвестный email или неверный пароль",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request, HttpServletResponse response) {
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
    @PostMapping("/refresh")
    public AuthResponse refresh(HttpServletRequest request, HttpServletResponse response) {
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
