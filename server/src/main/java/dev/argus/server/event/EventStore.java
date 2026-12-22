package dev.argus.server.event;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Plain SQL for events: the payload is JSONB and rows are append-only, so JPA adds nothing here. */
@Repository
public class EventStore {

	private final JdbcClient jdbc;
	private final ObjectMapper json;

	public EventStore(JdbcClient jdbc, ObjectMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	public UUID insert(long projectId, long issueId, EventPayload payload, List<OriginalFrame> originalFrames) {
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO events (id, project_id, issue_id, payload, original_frames)
				VALUES (:id, :projectId, :issueId, CAST(:payload AS jsonb), CAST(:originalFrames AS jsonb))
				""")
				.param("id", id)
				.param("projectId", projectId)
				.param("issueId", issueId)
				.param("payload", json.writeValueAsString(payload))
				.param("originalFrames", originalFrames.isEmpty() ? null : json.writeValueAsString(originalFrames))
				.update();
		return id;
	}

	public List<StoredEvent> latestForIssue(long issueId, int limit) {
		return jdbc.sql("""
				SELECT id, received_at, payload::text AS payload, original_frames::text AS original_frames
				FROM events
				WHERE issue_id = :issueId
				ORDER BY received_at DESC
				LIMIT :limit
				""")
				.param("issueId", issueId)
				.param("limit", limit)
				.query((rs, rowNum) -> new StoredEvent(
						rs.getObject("id", UUID.class),
						rs.getTimestamp("received_at").toInstant(),
						json.readValue(rs.getString("payload"), EventPayload.class),
						originalFrames(rs.getString("original_frames"))))
				.list();
	}

	private List<OriginalFrame> originalFrames(String stored) {
		return stored == null ? null : Arrays.asList(json.readValue(stored, OriginalFrame[].class));
	}
}
