package com.connect.core.messaging.dto;

/**
 * Application event published inside the writing transaction. Listeners must use
 * {@code @TransactionalEventListener(phase = AFTER_COMMIT)} so that nothing is announced for a
 * transaction that rolls back. Delivery is best effort: clients heal gaps from the durable event log.
 */
public record ChannelEventCommitted(ChannelEventEnvelope event) {
}
