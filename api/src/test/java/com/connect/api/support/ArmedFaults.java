package com.connect.api.support;

import com.connect.core.messaging.dto.ChannelEventEnvelope;
import com.connect.stream.StreamFaults;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test faults, armed per channel so concurrent tests in the shared context cannot trigger each other's.
 * Also counts how often each event passed each point, which is how tests observe duplicates.
 */
public final class ArmedFaults implements StreamFaults {

    private final Set<UUID> crashAfterPublish = ConcurrentHashMap.newKeySet();
    private final Map<String, Set<UUID>> crashAfterConsume = new ConcurrentHashMap<>();
    private final Set<UUID> dropLive = ConcurrentHashMap.newKeySet();
    private final Map<UUID, AtomicInteger> published = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> consumed = new ConcurrentHashMap<>();

    /** The relay "dies" once, right after the next event of the channel was acknowledged. */
    public void crashOnceAfterPublish(UUID channelId) {
        crashAfterPublish.add(channelId);
    }

    /** {@code consumer} "dies" once, right after committing the next event of the channel. */
    public void crashOnceAfterConsume(String consumer, UUID channelId) {
        crashAfterConsume.computeIfAbsent(consumer, c -> ConcurrentHashMap.newKeySet()).add(channelId);
    }

    /** Pub/Sub loses every live event of the channel until {@link #restoreLive}. */
    public void dropLive(UUID channelId) {
        dropLive.add(channelId);
    }

    public void restoreLive(UUID channelId) {
        dropLive.remove(channelId);
    }

    public int publishCount(UUID eventId) {
        AtomicInteger count = published.get(eventId);
        return count == null ? 0 : count.get();
    }

    public int consumeCount(String consumer, UUID eventId) {
        AtomicInteger count = consumed.get(consumer + "/" + eventId);
        return count == null ? 0 : count.get();
    }

    @Override
    public void afterPublish(ChannelEventEnvelope event) {
        published.computeIfAbsent(event.eventId(), id -> new AtomicInteger()).incrementAndGet();
        if (crashAfterPublish.remove(event.channelId())) {
            throw new SimulatedCrash("relay after broker ack, before marking event " + event.seq());
        }
    }

    @Override
    public void afterConsume(String consumer, ChannelEventEnvelope event) {
        consumed.computeIfAbsent(consumer + "/" + event.eventId(), id -> new AtomicInteger()).incrementAndGet();
        Set<UUID> armed = crashAfterConsume.get(consumer);
        if (armed != null && armed.remove(event.channelId())) {
            throw new SimulatedCrash(consumer + " after commit, before acknowledging event " + event.seq());
        }
    }

    @Override
    public boolean dropLive(ChannelEventEnvelope event) {
        return dropLive.contains(event.channelId());
    }
}
