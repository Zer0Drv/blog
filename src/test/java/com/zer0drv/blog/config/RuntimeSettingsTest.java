package com.zer0drv.blog.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class RuntimeSettingsTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withPropertyValues("DB_HOST=backend-db", "REDIS_HOST=backend-redis", "JWT_SECRET=fixture");

    @Test
    void prodKeepsRuntimeSettingsAndDisablesSqlLogging() {
        context.withPropertyValues("spring.profiles.active=prod").run(ctx -> {
            var env = ctx.getEnvironment();
            assertThat(env.getActiveProfiles()).containsExactly("prod");
            assertThat(env.getProperty("spring.datasource.url")).startsWith("jdbc:mysql://backend-db:");
            assertThat(env.getProperty("spring.data.redis.host")).isEqualTo("backend-redis");
            assertThat(env.getProperty("spring.flyway.enabled")).isEqualTo("true");
            assertThat(env.getProperty("jwt.secret")).isEqualTo("fixture");
            assertThat(env.getProperty("server.port")).isEqualTo("8082");
            assertThat(env.getProperty("logging.level.com.zer0drv.blog")).isEqualTo("INFO");
            assertThat(env.getProperty("logging.pattern.level")).contains("requestId");
            assertThat(env.getProperty("mybatis-plus.configuration.log-impl")).endsWith(".NoLoggingImpl");
            assertThat(env.getProperty("server.shutdown")).isEqualTo("graceful");
            assertThat(env.getProperty("spring.lifecycle.timeout-per-shutdown-phase")).isEqualTo("25s");
        });
    }

    @Test
    void legacyJarCanLoadProductionSettingsFromTheTwoMountedFiles() {
        context.withPropertyValues("spring.config.location=file:./src/main/resources/application-prod.yaml")
                .run(ctx -> {
                    var env = ctx.getEnvironment();
                    assertThat(env.getProperty("spring.datasource.url")).startsWith("jdbc:mysql://backend-db:");
                    assertThat(env.getProperty("spring.data.redis.host")).isEqualTo("backend-redis");
                    assertThat(env.getProperty("mybatis-plus.configuration.log-impl")).endsWith(".NoLoggingImpl");
                    assertThat(env.getProperty("server.port")).isEqualTo("8082");
                });
    }

    @Test
    void devStillUsesRuntimeSettingsWithSqlLogging() {
        context.withPropertyValues("spring.profiles.active=dev").run(ctx -> {
            var env = ctx.getEnvironment();
            assertThat(env.getProperty("server.port")).isEqualTo("8082");
            assertThat(env.getProperty("mybatis-plus.configuration.log-impl")).endsWith(".Slf4jImpl");
        });
    }
}
