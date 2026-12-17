package com.connect.api.realtime;

import java.nio.charset.StandardCharsets;

/**
 * A serialised outbound frame. Serialised once and shared by all subscribers of a channel.
 *
 * @param durable durable frames (events, subscription acks) must never be dropped silently: if they
 *                do not fit, the connection is closed with RESYNC_REQUIRED. Ephemeral frames (typing,
 *                presence in later phases) are simply dropped under pressure.
 */
record Frame(String text, int bytes, boolean durable) {

    static Frame durable(String text) {
        return new Frame(text, text.getBytes(StandardCharsets.UTF_8).length, true);
    }

    static Frame ephemeral(String text) {
        return new Frame(text, text.getBytes(StandardCharsets.UTF_8).length, false);
    }
}
