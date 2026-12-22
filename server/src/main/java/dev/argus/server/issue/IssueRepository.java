package dev.argus.server.issue;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;

public interface IssueRepository extends JpaRepository<Issue, Long> {

	/** {@code pattern} is a lower-case LIKE pattern with {@code !} as its escape character. */
	@Query("""
			SELECT i FROM Issue i
			WHERE i.projectId = :projectId
			  AND i.status IN :statuses
			  AND (LOWER(i.title) LIKE :pattern ESCAPE '!' OR LOWER(i.culprit) LIKE :pattern ESCAPE '!')
			ORDER BY i.lastSeen DESC, i.id DESC
			""")
	Page<Issue> search(Long projectId, Collection<IssueStatus> statuses, String pattern, Pageable pageable);
}
