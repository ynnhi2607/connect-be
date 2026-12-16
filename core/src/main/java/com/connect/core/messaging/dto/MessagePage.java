package com.connect.core.messaging.dto;

import java.util.List;

/**
 * One page of history, oldest first.
 *
 * @param hasMore    whether older messages exist
 * @param nextBefore cursor for the next (older) page: pass it as {@code before}; "0" when the page is empty
 * @param head       the channel's committed event head in the same snapshot as the page; realtime
 *                   catch-up (phase 2) starts after it
 */
public record MessagePage(List<MessageView> messages, boolean hasMore, String nextBefore, String head) {
}
