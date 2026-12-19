package com.connect.api.realtime;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** JSON frames of the realtime protocol (documented in contracts/asyncapi.yaml). */
final class Frames {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Frames() {
    }

    /** Wraps an event already serialised as JSON (as it arrives from the stream); no re-serialisation. */
    static String event(String eventJson) {
        return "{\"type\":\"event\",\"event\":" + eventJson + "}";
    }

    static String subscribed(UUID channelId, long head) {
        return write(Map.of("type", "subscribed", "channelId", channelId, "head", Long.toString(head)));
    }

    static String unsubscribed(UUID channelId, String reason) {
        return write(Map.of("type", "unsubscribed", "channelId", channelId, "reason", reason));
    }

    static String error(String code, String message, UUID channelId) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "error");
        frame.put("code", code);
        frame.put("message", message);
        if (channelId != null) {
            frame.put("channelId", channelId);
        }
        return write(frame);
    }

    /** Ephemeral "refetch {topic}" hint; carries no state. */
    static String hint(String topic) {
        return write(Map.of("type", "hint", "topic", topic));
    }

    /** Reply to a watch frame: what was accepted, and the current presence of the watched people. */
    static String watching(Collection<UUID> servers, Map<UUID, String> presence) {
        List<Map<String, Object>> statuses = presence.entrySet().stream()
                .map(entry -> Map.<String, Object>of("userId", entry.getKey(), "status", entry.getValue()))
                .toList();
        return write(Map.of("type", "watching", "servers", servers, "presence", statuses));
    }

    static String presence(UUID userId, String status) {
        return write(Map.of("type", "presence", "userId", userId, "status", status));
    }

    static String typing(UUID channelId, UUID userId, String displayName) {
        return write(Map.of("type", "typing", "channelId", channelId, "userId", userId, "displayName", displayName));
    }

    static String activity(UUID serverId, UUID channelId) {
        return write(Map.of("type", "activity", "serverId", serverId, "channelId", channelId));
    }

    static String pong() {
        return "{\"type\":\"pong\"}";
    }

    private static String write(Map<String, Object> frame) {
        return JSON.writeValueAsString(frame);
    }
}
