package dev.argus.server.event;

import java.time.Instant;
import java.util.UUID;

public record StoredEvent(UUID id, Instant receivedAt, EventPayload payload) {
}
