package com.connect.stream;

import com.connect.core.messaging.dto.ChannelEventEnvelope;

/** An event in transit: parsed for consumers that need fields, serialised once for those that forward it. */
public record StreamedEvent(ChannelEventEnvelope event, String json) {
}
