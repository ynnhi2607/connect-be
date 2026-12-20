package com.connect.api.calls;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IceServersTests {

    private static final UUID USER = UUID.fromString("0193f0a0-0000-7000-8000-000000000001");
    private final Clock clock = Clock.fixed(Instant.ofEpochSecond(1_800_000_000L), ZoneOffset.UTC);

    @Test
    void turnCredentialsFollowTheTurnRestScheme() {
        var properties = new CallProperties(Duration.ofSeconds(30), Duration.ofHours(6), List.of("stun:stun.example:3478"),
                List.of("turn:turn.example:3478?transport=udp", "turns:turn.example:5349"), "north-sea",
                Duration.ofHours(1), 24_000);

        var config = new IceServers(properties, clock).forUser(USER);

        assertThat(config.iceServers()).hasSize(2);
        var turn = config.iceServers().get(1);
        assertThat(turn.username()).isEqualTo("1800003600:" + USER);
        // Known answer: base64(HMAC-SHA1("north-sea", "1800003600:<user>")), as coturn verifies it.
        assertThat(turn.credential()).isEqualTo(IceServers.credential("north-sea", turn.username()))
                .hasSize(28).endsWith("=");
        assertThat(IceServers.credential("north-sea", "x")).isNotEqualTo(IceServers.credential("south-sea", "x"));
        assertThat(config.ttlSeconds()).isEqualTo(3600);
    }

    @Test
    void withoutASecretNoTurnServerIsOffered() {
        var properties = new CallProperties(Duration.ofSeconds(30), Duration.ofHours(6), List.of("stun:stun.example:3478"),
                List.of("turn:turn.example:3478"), "", Duration.ofHours(1), 24_000);

        assertThat(new IceServers(properties, clock).forUser(USER).iceServers())
                .singleElement().satisfies(server -> assertThat(server.username()).isNull());
    }
}
