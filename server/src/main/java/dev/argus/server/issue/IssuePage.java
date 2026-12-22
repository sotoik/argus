package dev.argus.server.issue;

import org.springframework.data.domain.Page;

import java.util.List;

/** One page of issues. {@code total} counts every match, not just the ones on this page. */
public record IssuePage(List<Issue> items, long total, int page, int size) {

	static IssuePage of(Page<Issue> page) {
		return new IssuePage(page.getContent(), page.getTotalElements(), page.getNumber(), page.getSize());
	}
}
