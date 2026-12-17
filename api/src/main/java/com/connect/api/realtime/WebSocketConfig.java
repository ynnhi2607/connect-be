package com.connect.api.realtime;

import com.connect.api.security.AppSecurityProperties;
import java.net.URI;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;
import org.springframework.web.socket.server.support.HttpSessionHandshakeInterceptor;

/**
 * Native WebSocket (no STOMP broker): one JSON protocol, one writer per socket, our own bounded
 * queues. Cross-site WebSocket hijacking is prevented by the Origin allowlist, because browsers send
 * cookies on cross-origin WebSocket handshakes and CSRF tokens do not apply to them.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
@EnableScheduling
class WebSocketConfig implements WebSocketConfigurer {

    static final String PATH = "/ws/v1";

    private final RealtimeHandler handler;
    private final AppSecurityProperties security;

    WebSocketConfig(RealtimeHandler handler, AppSecurityProperties security) {
        this.handler = handler;
        this.security = security;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, PATH)
                .addInterceptors(new HttpSessionHandshakeInterceptor())
                .setAllowedOrigins(allowedOrigins().toArray(String[]::new));
    }

    /** The frontend origin plus any explicitly configured CORS origins; nothing else. */
    Set<String> allowedOrigins() {
        Set<String> origins = new LinkedHashSet<>();
        URI frontend = security.frontendUrl();
        origins.add(frontend.getScheme() + "://" + frontend.getAuthority());
        origins.addAll(security.corsAllowedOrigins());
        return origins;
    }

    @Bean
    ServletServerContainerFactoryBean webSocketContainer(RealtimeProperties properties) {
        var container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(properties.maxInboundFrameBytes());
        container.setMaxBinaryMessageBufferSize(1024);
        return container;
    }
}
