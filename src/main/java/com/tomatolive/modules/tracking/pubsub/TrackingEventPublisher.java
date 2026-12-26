package com.tomatolive.modules.tracking.pubsub;

import com.tomatolive.modules.tracking.model.TrackingEvent;
import com.tomatolive.modules.tracking.model.TrackingEventType;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface TrackingEventPublisher {

    TrackingEvent publish(UUID orderId, TrackingEventType type, Map<String, Object> data);

    List<TrackingEvent> getEventsAfter(UUID orderId, String lastEventId);
}
