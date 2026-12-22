package dev.faultline.server.ingest;

import dev.faultline.server.event.EventPayload;
import dev.faultline.server.event.EventPayload.ExceptionInfo;
import dev.faultline.server.event.EventPayload.Frame;
import dev.faultline.server.event.EventStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class IngestService {

	private static final int MAX_TITLE_LENGTH = 200;

	private final JdbcClient jdbc;
	private final EventStore events;

	public IngestService(JdbcClient jdbc, EventStore events) {
		this.jdbc = jdbc;
		this.events = events;
	}

	@Transactional
	public UUID ingest(long projectId, EventPayload payload) {
		long issueId = upsertIssue(projectId, payload);
		return events.insert(projectId, issueId, payload);
	}

	/**
	 * Creates the issue on first sight, otherwise bumps its counter. One atomic
	 * statement, so two identical errors arriving at once cannot create two issues.
	 * A resolved issue that shows up again is reopened (a regression); an ignored
	 * one stays ignored.
	 */
	private long upsertIssue(long projectId, EventPayload payload) {
		ExceptionInfo exception = payload.exception();
		return jdbc.sql("""
				INSERT INTO issues (project_id, fingerprint, title, culprit, level)
				VALUES (:projectId, :fingerprint, :title, :culprit, :level)
				ON CONFLICT (project_id, fingerprint) DO UPDATE SET
				    last_seen   = now(),
				    event_count = issues.event_count + 1,
				    status      = CASE WHEN issues.status = 'RESOLVED' THEN 'UNRESOLVED' ELSE issues.status END
				RETURNING id
				""")
				.param("projectId", projectId)
				.param("fingerprint", Fingerprinter.fingerprint(exception))
				.param("title", title(exception))
				.param("culprit", culprit(exception))
				.param("level", payload.level())
				.query(Long.class)
				.single();
	}

	static String title(ExceptionInfo exception) {
		String message = exception.message();
		String title = message == null || message.isBlank() ? exception.type() : exception.type() + ": " + message;
		return title.length() > MAX_TITLE_LENGTH ? title.substring(0, MAX_TITLE_LENGTH) : title;
	}

	/** Where it blew up: the top frame, shown under the title in the issue list. */
	static String culprit(ExceptionInfo exception) {
		if (exception.frames() == null || exception.frames().isEmpty()) {
			return null;
		}
		Frame top = exception.frames().get(0);
		String function = top.function() == null ? "?" : top.function();
		return function + " (" + Fingerprinter.normalizeFile(top.file()) + ")";
	}
}
