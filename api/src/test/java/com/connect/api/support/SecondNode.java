package com.connect.api.support;

import com.connect.ConnectApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * A second, independent instance of the application on the same PostgreSQL and Redis, to prove
 * cross-instance claims (idempotency, sequencing, shared sessions) rather than in-process ones.
 */
public final class SecondNode implements AutoCloseable {

    private final ConfigurableApplicationContext context;

    private SecondNode(ConfigurableApplicationContext context) {
        this.context = context;
    }

    public static SecondNode start(PostgreSQLContainer postgres, GenericContainer<?> redis) {
        ConfigurableApplicationContext context = new SpringApplicationBuilder(ConnectApplication.class).run(
                "--server.port=0",
                "--spring.main.banner-mode=off",
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(),
                "--spring.data.redis.host=" + redis.getHost(),
                "--spring.data.redis.port=" + redis.getMappedPort(6379),
                "--app.security.frontend-url=" + IntegrationTest.FRONTEND,
                "--spring.security.oauth2.client.registration.google.client-id=connect-test",
                "--spring.security.oauth2.client.registration.google.client-secret=test-secret",
                "--spring.security.oauth2.client.registration.google.scope=openid,email,profile",
                "--spring.security.oauth2.client.provider.google.issuer-uri=" + IntegrationTest.issuerUri());
        return new SecondNode(context);
    }

    public String baseUrl() {
        return "http://localhost:" + context.getEnvironment().getProperty("local.server.port");
    }

    @Override
    public void close() {
        context.close();
    }
}
