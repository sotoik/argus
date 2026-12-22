package dev.argus.server.issue;

import dev.argus.server.account.Account;
import dev.argus.server.event.EventStore;
import dev.argus.server.event.StoredEvent;
import dev.argus.server.project.ProjectRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Like projects, issues of someone else's project answer 404. */
@RestController
@RequestMapping("/api")
public class IssueController {

	private final ProjectRepository projects;
	private final IssueRepository issues;
	private final EventStore events;

	public IssueController(ProjectRepository projects, IssueRepository issues, EventStore events) {
		this.projects = projects;
		this.issues = issues;
		this.events = events;
	}

	public record UpdateIssueRequest(@NotNull IssueStatus status) {
	}

	/** Newest activity first. {@code q} searches the title and the culprit, ignoring case. */
	@GetMapping("/projects/{projectId}/issues")
	public IssuePage list(@AuthenticationPrincipal Account account,
			@PathVariable Long projectId,
			@RequestParam(required = false) IssueStatus status,
			@RequestParam(defaultValue = "") @Size(max = 200) String q,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
		if (!projects.existsByIdAndOwnerId(projectId, account.id())) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found");
		}
		Set<IssueStatus> statuses = status == null ? EnumSet.allOf(IssueStatus.class) : EnumSet.of(status);
		return IssuePage.of(issues.search(projectId, statuses, containsPattern(q), PageRequest.of(page, size)));
	}

	/** Escapes the LIKE wildcards, so searching for "100%" or "load_user" matches those exact characters. */
	static String containsPattern(String q) {
		String literal = q.trim().toLowerCase(Locale.ROOT)
				.replace("!", "!!")
				.replace("%", "!%")
				.replace("_", "!_");
		return "%" + literal + "%";
	}

	@GetMapping("/issues/{id}")
	public Issue get(@AuthenticationPrincipal Account account, @PathVariable Long id) {
		return find(account, id);
	}

	@PatchMapping("/issues/{id}")
	@Transactional
	public Issue update(@AuthenticationPrincipal Account account, @PathVariable Long id,
			@Valid @RequestBody UpdateIssueRequest request) {
		Issue issue = find(account, id);
		issue.setStatus(request.status());
		return issue;
	}

	@GetMapping("/issues/{id}/events")
	public List<StoredEvent> events(@AuthenticationPrincipal Account account, @PathVariable Long id) {
		find(account, id);
		return events.latestForIssue(id, 50);
	}

	private Issue find(Account account, Long id) {
		return issues.findOwned(id, account.id())
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Issue not found"));
	}
}
