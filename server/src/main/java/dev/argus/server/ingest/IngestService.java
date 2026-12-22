package dev.argus.server.ingest;

import dev.argus.server.event.EventPayload;
import dev.argus.server.event.EventPayload.ExceptionInfo;
import dev.argus.server.event.EventPayload.Frame;
import dev.argus.server.event.EventStore;
import dev.argus.server.event.OriginalFrame;
import dev.argus.server.sourcemap.StackTranslator;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

@Service
public class IngestService {

	private static final int MAX_TITLE_LENGTH = 200;

	private final JdbcClient jdbc;
	private final EventStore events;
	private final StackTranslator translator;
	private final TransactionTemplate transaction;

	public IngestService(JdbcClient jdbc, EventStore events, StackTranslator translator,
			TransactionTemplate transaction) {
		this.jdbc = jdbc;
		this.events = events;
		this.translator = translator;
		this.transaction = transaction;
	}

	public UUID ingest(long projectId, EventPayload payload) {
		// Before the transaction: reading a large source map takes a moment, and rows should not be locked for that.
		List<OriginalFrame> originalFrames = translator.translate(projectId, payload.release(),
				payload.exception().frames());
		return transaction.execute(status -> {
			long issueId = upsertIssue(projectId, payload, originalFrames);
			return events.insert(projectId, issueId, payload, originalFrames);
		});
	}

	/**
	 * Creates the issue on first sight, otherwise bumps its counter. One atomic
	 * statement, so two identical errors arriving at once cannot create two issues.
	 * A resolved issue that shows up again is reopened (a regression); an ignored
	 * one stays ignored.
	 */
	private long upsertIssue(long projectId, EventPayload payload, List<OriginalFrame> originalFrames) {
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
				.param("fingerprint", Fingerprinter.fingerprint(exception, originalFrames))
				.param("title", title(exception))
				.param("culprit", culprit(exception, originalFrames))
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
	static String culprit(ExceptionInfo exception, List<OriginalFrame> originalFrames) {
		if (!originalFrames.isEmpty() && originalFrames.get(0) != null) {
			OriginalFrame top = originalFrames.get(0);
			return top.functionKnown() ? top.function() + " (" + top.file() + ")" : top.file() + ":" + top.line();
		}
		if (exception.frames() == null || exception.frames().isEmpty()) {
			return null;
		}
		Frame top = exception.frames().get(0);
		String function = top.function() == null ? "?" : top.function();
		return function + " (" + Fingerprinter.normalizeFile(top.file()) + ")";
	}
}
