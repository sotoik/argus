package dev.argus.server.event;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** {@code originalFrames} is null when the stack trace was not translated. */
public record StoredEvent(UUID id, Instant receivedAt, EventPayload payload, List<OriginalFrame> originalFrames) {
}
