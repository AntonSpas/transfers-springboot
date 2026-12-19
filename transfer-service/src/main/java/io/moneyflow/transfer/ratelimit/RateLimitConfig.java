package io.moneyflow.transfer.ratelimit;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Привязывает {@link RateLimitProperties} и настраивает клиент Redis так, чтобы его сбой не задерживал переводы:
 * короткие таймауты и отказ в командах при разрыве соединения вместо очереди (как в account-service).
 * Таймауты берутся из spring.data.redis.timeout и spring.data.redis.connect-timeout.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RateLimitProperties.class)
public class RateLimitConfig {

    @Bean
    LettuceClientConfigurationBuilderCustomizer rateLimitLettuceCustomizer(RedisProperties redis) {
        return builder -> builder.clientOptions(ClientOptions.builder()
                .autoReconnect(true)
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(redis.getConnectTimeout()).build())
                .timeoutOptions(TimeoutOptions.enabled(redis.getTimeout()))
                .build());
    }
}
