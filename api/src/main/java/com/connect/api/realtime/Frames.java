package com.connect.api.realtime;

import java.util.LinkedHashMap;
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

    static String pong() {
        return "{\"type\":\"pong\"}";
    }

    private static String write(Map<String, Object> frame) {
        return JSON.writeValueAsString(frame);
    }
}
