package com.connect.core.messaging.dto;

/**
 * @param me whether the viewing user is among those who reacted
 */
public record ReactionSummary(String emoji, long count, boolean me) {
}
