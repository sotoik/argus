package dev.faultline.server.ingest;

import dev.faultline.server.event.EventPayload.ExceptionInfo;
import dev.faultline.server.event.EventPayload.Frame;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * Decides which events are "the same problem". Two events with the same
 * fingerprint land in the same issue.
 *
 * With a stack trace: hash the exception type plus the function and file of the
 * top frames. Line and column numbers are left out on purpose, so an unrelated
 * edit higher up in a file does not split one issue into two.
 *
 * Without a stack trace: hash the type plus the message with numbers masked, so
 * "User 41 not found" and "User 97 not found" still group together.
 */
public final class Fingerprinter {

	static final int MAX_FRAMES = 5;

	private Fingerprinter() {
	}

	public static String fingerprint(ExceptionInfo exception) {
		StringBuilder input = new StringBuilder(exception.type());
		List<Frame> frames = exception.frames();

		if (frames == null || frames.isEmpty()) {
			input.append('\n').append(maskNumbers(exception.message()));
		}
		else {
			frames.stream().limit(MAX_FRAMES).forEach(frame -> input.append('\n')
					.append(frame.function() == null ? "?" : frame.function())
					.append('@')
					.append(normalizeFile(frame.file())));
		}
		return sha256(input.toString());
	}

	/** Drops the origin and query string: the same file served from two hosts is still the same file. */
	static String normalizeFile(String file) {
		if (file == null || file.isBlank()) {
			return "?";
		}
		String path = file.replaceFirst("^[a-zA-Z][a-zA-Z0-9+.-]*://[^/]*", "");
		int cut = indexOfAny(path, '?', '#');
		return cut >= 0 ? path.substring(0, cut) : path;
	}

	static String maskNumbers(String message) {
		return message == null ? "" : message.replaceAll("\\d+", "<n>");
	}

	private static int indexOfAny(String value, char first, char second) {
		int a = value.indexOf(first);
		int b = value.indexOf(second);
		if (a < 0) {
			return b;
		}
		return b < 0 ? a : Math.min(a, b);
	}

	private static String sha256(String input) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 is required by every Java runtime", e);
		}
	}
}
