package dev.argus.server.sourcemap;

import dev.argus.server.account.Account;
import dev.argus.server.ingest.Fingerprinter;
import dev.argus.server.project.ProjectRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@RestController
public class SourceMapController {

	public static final String KEY_HEADER = "X-Argus-Upload-Key";

	static final int MAX_BYTES = 20 * 1024 * 1024;

	private final SourceMapStore maps;
	private final ProjectRepository projects;
	private final ObjectMapper json;

	public SourceMapController(SourceMapStore maps, ProjectRepository projects, ObjectMapper json) {
		this.maps = maps;
		this.projects = projects;
		this.json = json;
	}

	public record UploadKey(String key) {
	}

	/** Called by the build of a site, not by a browser, so the upload key replaces the login. */
	@PutMapping("/api/sourcemaps/{projectId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void upload(@PathVariable Long projectId,
			@RequestParam @NotBlank @Size(max = 200) String release,
			@RequestParam @NotBlank @Size(max = 2000) String file,
			@RequestHeader(name = KEY_HEADER, required = false) String key,
			HttpServletRequest request) throws IOException {
		if (!maps.isUploadKey(projectId, key)) {
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown project or upload key");
		}
		// Read by hand and only now, so nobody without a key can make the server hold 20 MB.
		byte[] map = request.getInputStream().readNBytes(MAX_BYTES + 1);
		if (map.length > MAX_BYTES) {
			throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "A source map can be at most 20 MB");
		}
		if (!isSourceMap(map)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Not a version 3 source map");
		}
		try {
			maps.save(projectId, release, Fingerprinter.normalizeFile(file), map);
		}
		catch (SourceMapStore.ProjectFullException e) {
			throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE,
					"The source maps of this project take up too much space");
		}
	}

	/** Makes a new key. An old one stops working at once. */
	@PostMapping("/api/projects/{id}/upload-key")
	@ResponseStatus(HttpStatus.CREATED)
	public UploadKey newKey(@AuthenticationPrincipal Account account, @PathVariable Long id) {
		requireOwned(account, id);
		return new UploadKey(maps.newUploadKey(id));
	}

	@GetMapping("/api/projects/{id}/sourcemaps")
	public List<SourceMapStore.Release> releases(@AuthenticationPrincipal Account account, @PathVariable Long id) {
		requireOwned(account, id);
		return maps.releases(id);
	}

	private void requireOwned(Account account, Long id) {
		if (!projects.existsByIdAndOwnerId(id, account.id())) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found");
		}
	}

	/** Looks only at the outer fields and skips the rest, without building the whole document in memory. */
	private boolean isSourceMap(byte[] content) {
		Set<String> found = new HashSet<>();
		try (JsonParser parser = json.createParser(content)) {
			if (parser.nextToken() != JsonToken.START_OBJECT) {
				return false;
			}
			while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
				String name = parser.currentName();
				JsonToken value = parser.nextToken();
				boolean valid = switch (name) {
					case "version" -> value == JsonToken.VALUE_NUMBER_INT && parser.getIntValue() == 3;
					case "mappings" -> value == JsonToken.VALUE_STRING;
					case "sources" -> value == JsonToken.START_ARRAY;
					default -> true;
				};
				if (!valid) {
					return false;
				}
				found.add(name);
				parser.skipChildren();
			}
		}
		catch (JacksonException e) {
			return false;
		}
		return found.containsAll(Set.of("version", "mappings", "sources"));
	}
}
