package io.moneyflow.account.transfer;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Привязывает {@link ReversalProperties}. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ReversalProperties.class)
public class ReversalConfig {
}
