package dev.faultline.server.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * The wire format the SDK sends. This is the contract between sdk/ and server/:
 * a change here needs the matching change in sdk/src/types.ts.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EventPayload(
		@Size(max = 40) String timestamp,
		@NotNull @Pattern(regexp = "error|warning|info") String level,
		@Size(max = 40) String platform,
		@Size(max = 200) String release,
		@Size(max = 100) String environment,
		@NotNull @Valid ExceptionInfo exception,
		@Size(max = 100) List<@Valid Breadcrumb> breadcrumbs,
		@Size(max = 50) Map<@Size(max = 100) String, @Size(max = 500) String> tags,
		@Valid RequestInfo request) {

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record ExceptionInfo(
			@NotBlank @Size(max = 200) String type,
			@Size(max = 4000) String message,
			@Size(max = 100) List<@Valid Frame> frames) {
	}

	/** One line of a stack trace. Frames are ordered most recent call first. */
	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Frame(
			@Size(max = 500) String function,
			@Size(max = 2000) String file,
			Integer line,
			Integer column) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Breadcrumb(
			@Size(max = 40) String timestamp,
			@Size(max = 100) String category,
			@Size(max = 2000) String message) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record RequestInfo(
			@Size(max = 2000) String url,
			@Size(max = 1000) String userAgent) {
	}
}
