package com.connect.core.messaging.dto;

/** An outbox row that has not been published yet, with the event it carries. */
public record PendingEvent(long outboxId, ChannelEventEnvelope event) {
}
