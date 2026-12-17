package com.connect.core.messaging.dto;

import java.util.List;

/**
 * An ascending, contiguous range of channel events.
 *
 * @param nextAfter cursor to continue from (the last returned seq, or the requested {@code after})
 * @param hasMore   whether more events exist up to {@code through}
 * @param head      the committed head at the time of reading
 */
public record EventPage(List<ChannelEventEnvelope> events, String nextAfter, boolean hasMore, String head) {
}
