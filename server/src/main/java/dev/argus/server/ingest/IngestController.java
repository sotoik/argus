package dev.argus.server.ingest;

import dev.argus.server.event.EventPayload;
import dev.argus.server.limit.LimitProperties;
import dev.argus.server.limit.RateLimiter;
import dev.argus.server.project.Project;
import dev.argus.server.project.ProjectRepository;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/** The endpoint the SDK posts to. Called from any website, so CORS is open here (see CorsConfig). */
@RestController
public class IngestController {

	public static final String KEY_HEADER = "X-Argus-Key";

	private final ProjectRepository projects;
	private final IngestService ingest;
	private final RateLimiter<Long> perProject;

	public IngestController(ProjectRepository projects, IngestService ingest, LimitProperties limits) {
		this.projects = projects;
		this.ingest = ingest;
		this.perProject = new RateLimiter<>(limits.ingestPerMinute(), Duration.ofMinutes(1));
	}

	@PostMapping("/api/ingest/{projectId}/events")
	public ResponseEntity<Map<String, UUID>> receive(@PathVariable Long projectId,
			@RequestHeader(name = KEY_HEADER, required = false) String key,
			@Valid @RequestBody EventPayload payload) {
		Project project = projects.findById(projectId).orElse(null);
		// Same answer for "no such project" and "wrong key", so the endpoint does not reveal which ids exist.
		if (project == null || key == null || !sameKey(project.getPublicKey(), key)) {
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown project or key");
		}
		// After the key check, so requests with a wrong key cannot use up a project's allowance.
		long retryAfter = perProject.tryAcquire(projectId);
		if (retryAfter > 0) {
			return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
					.header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter))
					.build();
		}
		return ResponseEntity.accepted().body(Map.of("id", ingest.ingest(projectId, payload)));
	}

	private static boolean sameKey(String expected, String actual) {
		return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8));
	}
}
