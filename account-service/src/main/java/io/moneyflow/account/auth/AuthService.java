package io.moneyflow.account.auth;

import io.moneyflow.account.config.JwtProperties;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    /** BCrypt учитывает только первые 72 байта пароля. */
    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService tokenService;
    private final RefreshTokenService refreshTokens;
    private final long expiresInSeconds;
    /** Хеш-пустышка: при неизвестном email проверяем пароль так же долго, как при известном. */
    private final String dummyHash;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder,
                       JwtTokenService tokenService, RefreshTokenService refreshTokens,
                       JwtProperties jwtProperties) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.refreshTokens = refreshTokens;
        this.expiresInSeconds = jwtProperties.accessTokenTtl().toSeconds();
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    public AuthSession register(String email, String password, String firstName, String lastName) {
        if (!fitsBcrypt(password)) {
            throw new InvalidPasswordException("Password must be at most " + BCRYPT_MAX_BYTES + " bytes in UTF-8");
        }
        if (!PersonName.sameAlphabet(firstName, lastName)) {
            throw new InvalidNameException("First and last name must use the same alphabet");
        }
        if (users.existsByEmail(email)) {
            throw new EmailAlreadyRegisteredException();
        }
        User user;
        try {
            user = users.saveAndFlush(new User(email, passwordEncoder.encode(password), firstName, lastName));
        } catch (DataIntegrityViolationException e) {
            // гонка: параллельная регистрация того же email проскочила проверку, но не уникальный индекс
            throw new EmailAlreadyRegisteredException();
        }
        return session(user);
    }

    /** Профиль владельца access-токена. Пользователя с таким id нет: токен больше никого не представляет. */
    public MeResponse me(UUID userId) {
        User user = users.findById(userId).orElseThrow(AuthenticationRequiredException::new);
        return new MeResponse(user.getId(), user.getEmail(), user.getFirstName(), user.getLastName());
    }

    public AuthSession login(String email, String password) {
        Optional<User> found = users.findByEmail(email);
        String hash = found.map(User::getPasswordHash).orElse(dummyHash);
        boolean passwordMatches = fitsBcrypt(password) && passwordEncoder.matches(password, hash);
        if (found.isEmpty() || !passwordMatches) {
            throw new InvalidCredentialsException();
        }
        return session(found.get());
    }

    /**
     * Меняет refresh-токен на новый и выдаёт свежий access-токен. Любой отказ — одна и та же
     * {@link InvalidRefreshTokenException}: по ответу нельзя понять, был ли токен чужим, просроченным или использованным.
     */
    public AuthSession refresh(String rawRefreshToken) {
        if (!(refreshTokens.rotate(rawRefreshToken) instanceof RotationResult.Rotated rotated)) {
            throw new InvalidRefreshTokenException();
        }
        User user = users.findById(rotated.userId()).orElseThrow(InvalidRefreshTokenException::new);
        return new AuthSession(accessResponse(user), rotated.token());
    }

    /** Выход: отзывает всё семейство токенов. Неизвестный токен и повторный выход не ошибка. */
    public void logout(String rawRefreshToken) {
        refreshTokens.revokeFamilyOf(rawRefreshToken);
    }

    private AuthSession session(User user) {
        return new AuthSession(accessResponse(user), refreshTokens.issue(user.getId()));
    }

    private AuthResponse accessResponse(User user) {
        IssuedToken token = tokenService.issue(user);
        return new AuthResponse(user.getId(), token.value(), AuthResponse.BEARER, expiresInSeconds);
    }

    private static boolean fitsBcrypt(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= BCRYPT_MAX_BYTES;
    }
}
