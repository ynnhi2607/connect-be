package com.connect.api.voice;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A stand-in for the LiveKit room service: rooms with participants, and a log of calls received. */
final class FakeLiveKit implements AutoCloseable {

    record Call(String method, JsonNode body, String authorization) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpServer server;
    private final Map<String, List<String>> rooms = new ConcurrentHashMap<>();
    private final List<Call> calls = new CopyOnWriteArrayList<>();

    FakeLiveKit() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/twirp/livekit.RoomService/", exchange -> {
            String method = exchange.getRequestURI().getPath().substring("/twirp/livekit.RoomService/".length());
            JsonNode body = JSON.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            calls.add(new Call(method, body, exchange.getRequestHeaders().getFirst("Authorization")));
            String response = handle(method, body);
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void put(String room, String... identities) {
        rooms.put(room, new CopyOnWriteArrayList<>(List.of(identities)));
    }

    List<String> participants(String room) {
        return rooms.getOrDefault(room, List.of());
    }

    List<Call> calls(String method) {
        return calls.stream().filter(call -> call.method().equals(method)).toList();
    }

    private String handle(String method, JsonNode body) {
        String room = body.path("room").asString("");
        return switch (method) {
            case "ListRooms" -> {
                List<Map<String, Object>> list = new ArrayList<>();
                rooms.forEach((name, people) -> list.add(Map.of("name", name, "num_participants", people.size())));
                yield JSON.writeValueAsString(Map.of("rooms", list));
            }
            case "ListParticipants" -> JSON.writeValueAsString(Map.of("participants",
                    participants(room).stream().map(id -> Map.of("identity", id, "name", "Name of " + id)).toList()));
            case "RemoveParticipant" -> {
                rooms.getOrDefault(room, new ArrayList<>()).remove(body.path("identity").asString());
                yield "{}";
            }
            case "DeleteRoom" -> {
                rooms.remove(room);
                yield "{}";
            }
            default -> "{}";
        };
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
