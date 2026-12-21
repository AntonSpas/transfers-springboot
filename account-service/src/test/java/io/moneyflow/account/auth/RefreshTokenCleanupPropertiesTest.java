package io.moneyflow.account.auth;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefreshTokenCleanupPropertiesTest {

    @Test
    void rejectsNonPositiveInterval() {
        assertThatThrownBy(() -> new RefreshTokenCleanupProperties(true, Duration.ZERO, 10))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBatchSizeBelowOne() {
        assertThatThrownBy(() -> new RefreshTokenCleanupProperties(true, Duration.ofHours(1), 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
