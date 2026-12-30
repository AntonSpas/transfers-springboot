package io.moneyflow.account.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Верхняя граница пароля 72: BCrypt учитывает только первые 72 байта (байты проверяются ещё и в AuthService). */
public record RegisterRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(min = 8, max = 72) String password,
        @NotBlank @Size(min = PersonName.MIN_LENGTH, max = PersonName.MAX_LENGTH)
        @Pattern(regexp = PersonName.PATTERN) String firstName,
        @NotBlank @Size(min = PersonName.MIN_LENGTH, max = PersonName.MAX_LENGTH)
        @Pattern(regexp = PersonName.PATTERN) String lastName
) {

    public RegisterRequest {
        firstName = PersonName.normalize(firstName);
        lastName = PersonName.normalize(lastName);
    }

    // пароль и имя не должны попадать в логи
    @Override
    public String toString() {
        return "RegisterRequest[email=" + email + ", password=redacted]";
    }
}
