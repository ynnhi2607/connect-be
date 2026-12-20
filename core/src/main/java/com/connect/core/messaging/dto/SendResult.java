package com.connect.core.messaging.dto;

/**
 * @param replayed true when the command id had already been executed and the stored result is returned
 */
public record SendResult(MessageView message, boolean replayed) {
}
