package dev.faultline.server.ingest;

import dev.faultline.server.event.EventPayload;
import dev.faultline.server.project.Project;
import dev.faultline.server.project.ProjectRepository;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;

/** The endpoint the SDK posts to. Called from any website, so CORS is open here (see CorsConfig). */
@RestController
public class IngestController {

	public static final String KEY_HEADER = "X-Faultline-Key";

	private final ProjectRepository projects;
	private final IngestService ingest;

	public IngestController(ProjectRepository projects, IngestService ingest) {
		this.projects = projects;
		this.ingest = ingest;
	}

	@PostMapping("/api/ingest/{projectId}/events")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public Map<String, UUID> receive(@PathVariable Long projectId,
			@RequestHeader(name = KEY_HEADER, required = false) String key,
			@Valid @RequestBody EventPayload payload) {
		Project project = projects.findById(projectId).orElse(null);
		// Same answer for "no such project" and "wrong key", so the endpoint does not reveal which ids exist.
		if (project == null || key == null || !sameKey(project.getPublicKey(), key)) {
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown project or key");
		}
		return Map.of("id", ingest.ingest(projectId, payload));
	}

	private static boolean sameKey(String expected, String actual) {
		return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8));
	}
}
