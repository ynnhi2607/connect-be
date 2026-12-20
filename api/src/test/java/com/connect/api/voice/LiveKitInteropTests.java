package com.connect.api.voice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

/**
 * Our hand-made tokens against a real LiveKit server (dev mode keys): the room service accepts the admin
 * token, the server's own validation endpoint accepts the join token, and a wrong secret is refused.
 */
class LiveKitInteropTests {

    private static final GenericContainer<?> LIVEKIT =
            new GenericContainer<>(DockerImageName.parse("livekit/livekit-server:v1.9.0"))
                    .withCommand("--dev", "--bind", "0.0.0.0")
                    .withExposedPorts(7880)
                    .waitingFor(Wait.forHttp("/").forStatusCode(200));

    private static String httpUrl;

    @BeforeAll
    static void start() {
        LIVEKIT.start();
        httpUrl = "http://" + LIVEKIT.getHost() + ":" + LIVEKIT.getMappedPort(7880);
    }

    @AfterAll
    static void stop() {
        LIVEKIT.stop();
    }

    private static VoiceProperties properties(String secret) {
        return new VoiceProperties(httpUrl.replaceFirst("^http", "ws"), httpUrl, "devkey", secret,
                Duration.ofMinutes(5), Duration.ofSeconds(30));
    }

    private static LiveKitRooms rooms(VoiceProperties properties) {
        JsonMapper json = JsonMapper.builder().build();
        return new LiveKitRooms(properties, new LiveKitTokens(properties, json, Clock.systemUTC()), json);
    }

    @Test
    void theRoomServiceAcceptsOurAdminToken() {
        LiveKitRooms rooms = rooms(properties("secret"));

        assertThat(rooms.rooms("voice:")).isEmpty();
        rooms.deleteRoom("voice:does-not-exist");
    }

    @Test
    void liveKitValidatesOurJoinToken() throws Exception {
        VoiceProperties properties = properties("secret");
        String token = new LiveKitTokens(properties, JsonMapper.builder().build(), Clock.systemUTC())
                .join("voice:test:room", UUID.randomUUID(), "Ana");

        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(httpUrl + "/rtc/validate?access_token=" + token)).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void aTokenSignedWithTheWrongSecretIsRefused() {
        LiveKitRooms rooms = rooms(properties("not-the-secret"));

        assertThatThrownBy(() -> rooms.rooms("voice:")).isInstanceOf(LiveKitRooms.LiveKitException.class);
    }
}
