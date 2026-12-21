package io.moneyflow.transfer.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.moneyflow.transfer.ratelimit.RateLimitProperties.Rule;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RateLimitPropertiesTest {

    @Test
    void default_isThirtyPerMinute_andEnabled() {
        RateLimitProperties p = new RateLimitProperties(true, null);

        assertThat(p.enabled()).isTrue();
        assertThat(p.transfer()).isEqualTo(new Rule(30, Duration.ofMinutes(1)));
    }

    @Test
    void ruleWithZeroLimit_isRejected() {
        assertThatThrownBy(() -> new Rule(0, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("limit");
    }

    @Test
    void ruleWithWindowShorterThanOneSecond_isRejected() {
        assertThatThrownBy(() -> new Rule(5, Duration.ofMillis(999)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("window");
        assertThatThrownBy(() -> new Rule(5, null)).isInstanceOf(IllegalArgumentException.class);
    }
}
