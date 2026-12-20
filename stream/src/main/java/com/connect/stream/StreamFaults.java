package com.connect.stream;

import com.connect.core.messaging.dto.ChannelEventEnvelope;

/**
 * Fault injection points for the fault lab and the T07-T12 tests. Production uses {@link #NONE}; an
 * implementation throwing {@link SimulatedCrash} behaves like a process dying at that point.
 */
public interface StreamFaults {

    StreamFaults NONE = new StreamFaults() {
    };

    /** After the transport acknowledged an event, before the outbox row is marked published. */
    default void afterPublish(ChannelEventEnvelope event) {
    }

    /** After a consumer committed its side effect, before the delivery is acknowledged (offset commit). */
    default void afterConsume(String consumer, ChannelEventEnvelope event) {
    }

    /** @return true to lose the live (Redis) delivery of this event, as Pub/Sub may */
    default boolean dropLive(ChannelEventEnvelope event) {
        return false;
    }

    /** Thrown by fault hooks to simulate a crash at that point. */
    final class SimulatedCrash extends RuntimeException {

        public SimulatedCrash(String where) {
            super("Simulated crash: " + where, null, false, false);
        }
    }
}
