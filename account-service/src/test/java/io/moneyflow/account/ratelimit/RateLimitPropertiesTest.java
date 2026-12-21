package io.moneyflow.account.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.moneyflow.account.ratelimit.RateLimitProperties.Rule;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RateLimitPropertiesTest {

    @Test
    void defaults_matchTheApprovedRules() {
        RateLimitProperties p = RateLimitProperties.defaults();

        assertThat(p.enabled()).isTrue();
        assertThat(p.login()).isEqualTo(new Rule(10, Duration.ofMinutes(15)));
        assertThat(p.register()).isEqualTo(new Rule(10, Duration.ofHours(1)));
        assertThat(p.refresh()).isEqualTo(new Rule(30, Duration.ofMinutes(1)));
        assertThat(p.lookup()).isEqualTo(new Rule(20, Duration.ofMinutes(10)));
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
