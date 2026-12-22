package dev.faultline.server.issue;

import dev.faultline.server.event.EventStore;
import dev.faultline.server.event.StoredEvent;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api")
public class IssueController {

	private final IssueRepository issues;
	private final EventStore events;

	public IssueController(IssueRepository issues, EventStore events) {
		this.issues = issues;
		this.events = events;
	}

	public record UpdateIssueRequest(@NotNull IssueStatus status) {
	}

	@GetMapping("/projects/{projectId}/issues")
	public List<Issue> list(@PathVariable Long projectId, @RequestParam(required = false) IssueStatus status) {
		return status == null
				? issues.findByProjectIdOrderByLastSeenDesc(projectId)
				: issues.findByProjectIdAndStatusOrderByLastSeenDesc(projectId, status);
	}

	@GetMapping("/issues/{id}")
	public Issue get(@PathVariable Long id) {
		return find(id);
	}

	@PatchMapping("/issues/{id}")
	@Transactional
	public Issue update(@PathVariable Long id, @Valid @RequestBody UpdateIssueRequest request) {
		Issue issue = find(id);
		issue.setStatus(request.status());
		return issue;
	}

	@GetMapping("/issues/{id}/events")
	public List<StoredEvent> events(@PathVariable Long id) {
		find(id);
		return events.latestForIssue(id, 50);
	}

	private Issue find(Long id) {
		return issues.findById(id)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Issue not found"));
	}
}
