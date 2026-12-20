package com.connect.api.voice;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Voice channels through a LiveKit SFU (self-hosted or LiveKit Cloud; both take the same tokens).
 *
 * @param url           WebSocket URL browsers connect to (e.g. wss://voice.example.com)
 * @param apiUrl        HTTP URL of the same server for the room service (defaults to {@code url})
 * @param apiKey        LiveKit API key; empty disables voice (joining answers 503 voice_unavailable)
 * @param apiSecret     LiveKit API secret (signs join tokens; never sent to clients)
 * @param tokenTtl      join tokens expire after this; a removed member cannot rejoin with an old one
 * @param auditInterval how often room participants are re-checked against server membership
 */
@ConfigurationProperties("app.voice")
public record VoiceProperties(
        @DefaultValue("") String url,
        @DefaultValue("") String apiUrl,
        @DefaultValue("") String apiKey,
        @DefaultValue("") String apiSecret,
        @DefaultValue("5m") Duration tokenTtl,
        @DefaultValue("30s") Duration auditInterval) {

    public boolean enabled() {
        return !url.isBlank() && !apiKey.isBlank() && !apiSecret.isBlank();
    }

    /** The room service base URL: {@code apiUrl}, or {@code url} with ws(s) replaced by http(s). */
    public String serviceUrl() {
        String base = apiUrl.isBlank() ? url.replaceFirst("^ws", "http") : apiUrl;
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }
}
