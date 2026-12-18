package com.connect.stream;

import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Publishes each event to {@code relay:live:{channelId}}; every gateway node with a local subscriber
 * forwards it. Exactly one fan-out consumer group handles an event, so it is published once, not once
 * per gateway. A publish that fails throws, so the event is retried; a publish that "succeeds" can still
 * be lost by Pub/Sub, which the clients' head polling repairs.
 */
public final class LiveFanout implements EventConsumer {

    private final StringRedisTemplate redis;
    private final StreamFaults faults;

    public LiveFanout(StringRedisTemplate redis, StreamFaults faults) {
        this.redis = redis;
        this.faults = faults;
    }

    @Override
    public String name() {
        return "fanout";
    }

    /** Skipping an event would hide it from every live client until their next head poll. */
    @Override
    public boolean retryForever() {
        return true;
    }

    @Override
    public void accept(StreamedEvent event) {
        if (faults.dropLive(event.event())) {
            return;
        }
        redis.convertAndSend(LiveChannels.live(event.event().channelId()), event.json());
    }
}
