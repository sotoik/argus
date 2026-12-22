package dev.faultline.server.issue;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface IssueRepository extends JpaRepository<Issue, Long> {

	List<Issue> findByProjectIdOrderByLastSeenDesc(Long projectId);

	List<Issue> findByProjectIdAndStatusOrderByLastSeenDesc(Long projectId, IssueStatus status);
}
