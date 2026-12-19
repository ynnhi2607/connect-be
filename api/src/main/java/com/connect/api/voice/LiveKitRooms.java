package com.connect.api.voice;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The LiveKit room service (Twirp over HTTP, JSON). Used to see who is in a voice channel and to remove
 * people who lost access. "Not found" (empty room, already gone) is not an error.
 */
@Component
class LiveKitRooms {

    /** A participant as the room service reports it. */
    record Participant(String identity, String name) {
    }

    /** A room and how many people are in it. */
    record Room(String name, int participants) {
    }

    private final VoiceProperties properties;
    private final LiveKitTokens tokens;
    private final JsonMapper json;
    private final RestClient http;

    LiveKitRooms(VoiceProperties properties, LiveKitTokens tokens, JsonMapper json) {
        this.properties = properties;
        this.tokens = tokens;
        this.json = json;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    /** Rooms whose name starts with {@code prefix}. */
    List<Room> rooms(String prefix) {
        JsonNode body = call("ListRooms", null, Map.of());
        List<Room> rooms = new ArrayList<>();
        body.path("rooms").forEach(room -> {
            String name = room.path("name").asString("");
            if (name.startsWith(prefix)) {
                int count = room.has("num_participants") ? room.path("num_participants").asInt()
                        : room.path("numParticipants").asInt();
                rooms.add(new Room(name, count));
            }
        });
        return rooms;
    }

    List<Participant> participants(String room) {
        JsonNode body = call("ListParticipants", room, Map.of("room", room));
        List<Participant> participants = new ArrayList<>();
        body.path("participants").forEach(p -> participants.add(
                new Participant(p.path("identity").asString(""), p.path("name").asString(""))));
        return participants;
    }

    void removeParticipant(String room, String identity) {
        call("RemoveParticipant", room, Map.of("room", room, "identity", identity));
    }

    void deleteRoom(String room) {
        call("DeleteRoom", room, Map.of("room", room));
    }

    private JsonNode call(String method, String room, Map<String, Object> request) {
        String response = http.post()
                .uri(properties.serviceUrl() + "/twirp/livekit.RoomService/" + method)
                .header("Authorization", "Bearer " + tokens.admin(room))
                .contentType(MediaType.APPLICATION_JSON)
                .body(json.writeValueAsString(request))
                .exchange((req, res) -> {
                    HttpStatusCode status = res.getStatusCode();
                    String text = new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    if (status.value() == 404) {
                        return "{}";
                    }
                    if (status.isError()) {
                        throw new LiveKitException(method + " failed with " + status.value() + ": " + text);
                    }
                    return text;
                });
        return json.readTree(response == null || response.isBlank() ? "{}" : response);
    }

    /** The room service is unreachable or refused a call. */
    static final class LiveKitException extends RuntimeException {

        LiveKitException(String message) {
            super(message);
        }
    }
}
