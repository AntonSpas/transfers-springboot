package io.moneyflow.account.fee;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Привязывает {@link FeeProperties} всегда: неверная конфигурация комиссий останавливает старт, даже если ставка 0. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(FeeProperties.class)
public class FeeConfig {
}
