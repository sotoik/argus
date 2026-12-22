package dev.argus.server.project;

import dev.argus.server.account.Account;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;

/** Every method works on the signed-in person's own projects. Someone else's project is a 404, as if it did not exist. */
@RestController
@RequestMapping("/api/projects")
public class ProjectController {

	private static final SecureRandom RANDOM = new SecureRandom();

	private final ProjectRepository projects;

	public ProjectController(ProjectRepository projects) {
		this.projects = projects;
	}

	public record ProjectRequest(@NotBlank @Size(max = 100) String name) {
	}

	@GetMapping
	public List<Project> list(@AuthenticationPrincipal Account account) {
		return projects.findByOwnerIdOrderById(account.id());
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public Project create(@AuthenticationPrincipal Account account, @Valid @RequestBody ProjectRequest request) {
		return projects.save(new Project(account.id(), request.name().trim(), newPublicKey()));
	}

	@GetMapping("/{id}")
	public Project get(@AuthenticationPrincipal Account account, @PathVariable Long id) {
		return find(account, id);
	}

	@PatchMapping("/{id}")
	@Transactional
	public Project rename(@AuthenticationPrincipal Account account, @PathVariable Long id,
			@Valid @RequestBody ProjectRequest request) {
		Project project = find(account, id);
		project.setName(request.name().trim());
		return project;
	}

	/** Its issues and events go with it, through ON DELETE CASCADE in the schema. */
	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	public void delete(@AuthenticationPrincipal Account account, @PathVariable Long id) {
		projects.delete(find(account, id));
	}

	private Project find(Account account, Long id) {
		return projects.findByIdAndOwnerId(id, account.id())
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
	}

	private static String newPublicKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return HexFormat.of().formatHex(bytes);
	}
}
