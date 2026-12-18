package io.moneyflow.account.config;

import io.moneyflow.account.auth.RefreshTokenCleanupProperties;
import io.moneyflow.account.auth.RefreshTokenProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({RefreshTokenProperties.class, RefreshTokenCleanupProperties.class})
public class RefreshTokenConfig {
}
