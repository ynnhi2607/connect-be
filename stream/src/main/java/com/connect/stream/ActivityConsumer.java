package com.connect.stream;

import com.connect.core.activity.ActivityProjector;

/** Adapts the activity projection (deduplicated by its consumer inbox) to the stream. */
public final class ActivityConsumer implements EventConsumer {

    private final ActivityProjector projector;

    public ActivityConsumer(ActivityProjector projector) {
        this.projector = projector;
    }

    @Override
    public String name() {
        return ActivityProjector.CONSUMER;
    }

    @Override
    public void accept(StreamedEvent event) {
        projector.apply(event.event());
    }
}
