package dev.faultline.server.issue;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Read model for the dashboard. Rows are created and counted by
 * {@link dev.faultline.server.ingest.IngestService} with a single SQL upsert,
 * so the only field changed through JPA is {@code status}.
 */
@Entity
@Table(name = "issues")
public class Issue {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "project_id", nullable = false, updatable = false)
	private Long projectId;

	@Column(nullable = false, updatable = false)
	private String fingerprint;

	@Column(nullable = false, updatable = false)
	private String title;

	@Column(updatable = false)
	private String culprit;

	@Column(nullable = false, updatable = false)
	private String level;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private IssueStatus status;

	@Column(name = "first_seen", nullable = false, updatable = false)
	private Instant firstSeen;

	@Column(name = "last_seen", nullable = false, updatable = false)
	private Instant lastSeen;

	@Column(name = "event_count", nullable = false, updatable = false)
	private long eventCount;

	protected Issue() {
	}

	public Long getId() {
		return id;
	}

	public Long getProjectId() {
		return projectId;
	}

	public String getFingerprint() {
		return fingerprint;
	}

	public String getTitle() {
		return title;
	}

	public String getCulprit() {
		return culprit;
	}

	public String getLevel() {
		return level;
	}

	public IssueStatus getStatus() {
		return status;
	}

	public void setStatus(IssueStatus status) {
		this.status = status;
	}

	public Instant getFirstSeen() {
		return firstSeen;
	}

	public Instant getLastSeen() {
		return lastSeen;
	}

	public long getEventCount() {
		return eventCount;
	}
}
