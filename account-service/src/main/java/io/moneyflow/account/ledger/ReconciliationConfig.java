package io.moneyflow.account.ledger;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Привязывает {@link ReconciliationProperties} всегда, в том числе при выключенной сверке. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ReconciliationProperties.class)
public class ReconciliationConfig {
}
