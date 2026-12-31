package io.moneyflow.notification.consumer;

import io.moneyflow.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Основной топик и DLT. Бин {@link NewTopic} создаёт только включённый потребитель ({@code app.consumer.enabled=true}):
 * при его наличии {@code KafkaAdmin} на старте ходит к брокеру и без брокера ждёт до 30 секунд, а в тестовых
 * контекстах без Kafka это недопустимо. Если топик уже есть, ничего не меняется.
 *
 * <p>Основной топик {@code transfers.events.v1} объявляют и {@code transfer-service}, и этот сервис, с одним и тем же
 * числом партиций: кто стартовал первым, тот и создаёт, причём до запуска слушателя. Иначе потребитель, подписавшись
 * раньше, получил бы автоматически созданный топик с одной партицией, а о добавленных позже узнал бы только при
 * обновлении метаданных (по умолчанию раз в 5 минут), и уведомления из них задерживались бы. Автосоздание топиков
 * потребителем поэтому выключено ({@code allow.auto.create.topics}).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.consumer", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ConsumerTopicConfig {

    @Bean
    NewTopic transferEventsTopic() {
        return TopicBuilder.name(Topics.TRANSFER_EVENTS)
                .partitions(Topics.TRANSFER_EVENTS_PARTITIONS)
                .replicas(ConsumerErrorHandlingConfig.DLT_REPLICAS)
                .build();
    }

    @Bean
    NewTopic transferEventsDltTopic() {
        return TopicBuilder.name(ConsumerErrorHandlingConfig.DLT_TOPIC)
                .partitions(ConsumerErrorHandlingConfig.DLT_PARTITIONS)
                .replicas(ConsumerErrorHandlingConfig.DLT_REPLICAS)
                .build();
    }
}
