package com.connect.stream;

import com.connect.core.messaging.dto.ChannelEventEnvelope;
import tools.jackson.databind.json.JsonMapper;

/** The wire format on Kafka and Redis: the same JSON envelope clients get from the events API. */
public final class EventCodec {

    private final JsonMapper json;

    public EventCodec(JsonMapper json) {
        this.json = json;
    }

    public StreamedEvent encode(ChannelEventEnvelope event) {
        return new StreamedEvent(event, json.writeValueAsString(event));
    }

    public StreamedEvent decode(String value) {
        return new StreamedEvent(json.readValue(value, ChannelEventEnvelope.class), value);
    }
}
