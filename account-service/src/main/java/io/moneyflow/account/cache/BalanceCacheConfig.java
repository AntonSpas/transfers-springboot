package io.moneyflow.account.cache;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Привязывает {@link BalanceCacheProperties} всегда (в том числе при выключенном кэше) и настраивает клиент Redis так,
 * чтобы его сбой не задерживал запросы: короткие таймауты и отказ в командах при разрыве соединения вместо очереди.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(BalanceCacheProperties.class)
public class BalanceCacheConfig {

    /**
     * REJECT_COMMANDS: пока соединения нет, команда сразу получает ошибку, а не копится в буфере до восстановления
     * (по умолчанию буфер растёт, и после возвращения Redis в него уходят устаревшие записи).
     * Таймауты берутся из spring.data.redis.timeout и spring.data.redis.connect-timeout.
     */
    @Bean
    LettuceClientConfigurationBuilderCustomizer balanceCacheLettuceCustomizer(RedisProperties redis) {
        return builder -> builder.clientOptions(ClientOptions.builder()
                .autoReconnect(true)
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(redis.getConnectTimeout()).build())
                .timeoutOptions(TimeoutOptions.enabled(redis.getTimeout()))
                .build());
    }
}
