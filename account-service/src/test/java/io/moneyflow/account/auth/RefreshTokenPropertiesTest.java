package io.moneyflow.account.auth;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefreshTokenPropertiesTest {

    @Test
    void acceptsMaxLifetimeEqualToTtl() {
        assertThatCode(() -> new RefreshTokenProperties(Duration.ofDays(7), Duration.ofDays(7)))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsZeroOrNegativeTtl() {
        assertThatThrownBy(() -> new RefreshTokenProperties(Duration.ZERO, Duration.ofDays(30)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RefreshTokenProperties(Duration.ofDays(-1), Duration.ofDays(30)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMaxLifetimeShorterThanTtl() {
        assertThatThrownBy(() -> new RefreshTokenProperties(Duration.ofDays(7), Duration.ofDays(6)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
