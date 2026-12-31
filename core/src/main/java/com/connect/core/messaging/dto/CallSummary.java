package com.connect.core.messaging.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * How a 1:1 call ended, attached to the CALL message the server posts in the conversation.
 *
 * @param outcome         COMPLETED (answered), MISSED (never answered) or DECLINED
 * @param durationSeconds talk time for completed calls, otherwise null
 */
public record CallSummary(
        @Schema(allowableValues = {"COMPLETED", "MISSED", "DECLINED"}) String outcome,
        boolean video,
        @Schema(types = {"integer", "null"}, description = "Talk time in seconds for completed calls")
        Integer durationSeconds) {

    public static final String COMPLETED = "COMPLETED";
    public static final String MISSED = "MISSED";
    public static final String DECLINED = "DECLINED";

    /** Readable summary stored as the message body (previews, inbox, clients without call rendering). */
    public String describe() {
        String kind = video ? "video call" : "voice call";
        return switch (outcome) {
            case COMPLETED -> capitalize(kind) + " · " + duration(durationSeconds == null ? 0 : durationSeconds);
            case DECLINED -> "Declined " + kind;
            default -> "Missed " + kind;
        };
    }

    private static String duration(int seconds) {
        return seconds >= 3600
                ? "%d:%02d:%02d".formatted(seconds / 3600, seconds % 3600 / 60, seconds % 60)
                : "%d:%02d".formatted(seconds / 60, seconds % 60);
    }

    private static String capitalize(String text) {
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
