package io.moneyflow.account.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Размер пула и {@code lock_timeout} задаются переменными окружения {@code ACCOUNT_DB_POOL_SIZE} и
 * {@code ACCOUNT_DB_LOCK_TIMEOUT}; без них действуют прежние значения. Проверяется сам {@code application.yml}
 * без контекста приложения: так на результат не влияют окружение и локальный файл {@code .env}.
 * Что {@code lock_timeout} действительно доходит до соединений, проверяет {@code LockTimeoutTest}.
 */
class DataSourceSettingsTest {

    private static final String POOL_SIZE = "spring.datasource.hikari.maximum-pool-size";
    private static final String INIT_SQL = "spring.datasource.hikari.connection-init-sql";

    @Test
    void defaultsStayAsBefore() throws IOException {
        PropertySourcesPropertyResolver properties = resolver(Map.of());

        assertThat(properties.getProperty(POOL_SIZE, Integer.class)).isEqualTo(10);
        assertThat(properties.getProperty(INIT_SQL)).isEqualTo("SET lock_timeout = '5s'");
    }

    @Test
    void environmentVariablesOverrideTheDefaults() throws IOException {
        PropertySourcesPropertyResolver properties = resolver(Map.of(
                "ACCOUNT_DB_POOL_SIZE", "25",
                "ACCOUNT_DB_LOCK_TIMEOUT", "2500ms"));

        assertThat(properties.getProperty(POOL_SIZE, Integer.class)).isEqualTo(25);
        assertThat(properties.getProperty(INIT_SQL)).isEqualTo("SET lock_timeout = '2500ms'");
    }

    private static PropertySourcesPropertyResolver resolver(Map<String, Object> environment) throws IOException {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new MapPropertySource("environment", environment));
        // путь от каталога модуля: из него Surefire и IDE запускают тесты
        new YamlPropertySourceLoader()
                .load("application", new FileSystemResource("src/main/resources/application.yml"))
                .forEach(sources::addLast);
        return new PropertySourcesPropertyResolver(sources);
    }
}
