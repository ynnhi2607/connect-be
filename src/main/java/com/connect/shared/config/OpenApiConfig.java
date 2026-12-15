package com.connect.shared.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

    @Bean
    OpenAPI connectOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Connect API")
                        .version("v1")
                        .description("""
                                Session-cookie authenticated API. Errors use RFC 9457 Problem Details with a stable \
                                `code` and a `requestId`. Unsafe methods require the `X-XSRF-TOKEN` header \
                                (value of the `XSRF-TOKEN` cookie)."""))
                // Relative server keeps the published contract identical across environments.
                .servers(List.of(new Server().url("/")))
                .components(new Components().addSecuritySchemes("session", new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.COOKIE)
                        .name("CONNECT_SESSION")))
                .addSecurityItem(new SecurityRequirement().addList("session"));
    }
}
