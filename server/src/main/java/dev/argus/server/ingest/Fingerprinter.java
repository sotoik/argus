package dev.argus.server.ingest;

import dev.argus.server.common.Sha256;
import dev.argus.server.event.EventPayload.ExceptionInfo;
import dev.argus.server.event.EventPayload.Frame;
import dev.argus.server.event.OriginalFrame;

import java.util.List;
import java.util.Objects;

/**
 * Decides which events are "the same problem". Two events with the same
 * fingerprint land in the same issue.
 *
 * With a stack trace: hash the exception type plus the function and file of the
 * top frames. Line and column numbers are left out on purpose, so an unrelated
 * edit higher up in a file does not split one issue into two.
 *
 * When source maps translated the stack trace, the original places are used, because the
 * names in a minified build change with every deploy.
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
		return Sha256.hex(input.toString());
	}

	/** {@code originalFrames} is the translated stack trace. Empty or with nulls where there is no translation. */
	public static String fingerprint(ExceptionInfo exception, List<OriginalFrame> originalFrames) {
		List<OriginalFrame> translated = originalFrames.stream().filter(Objects::nonNull).limit(MAX_FRAMES).toList();
		if (translated.isEmpty()) {
			return fingerprint(exception);
		}
		StringBuilder input = new StringBuilder(exception.type());
		for (OriginalFrame frame : translated) {
			// Without the function's real name, the code on that line tells places in a file apart.
			// Unlike the line number it survives edits elsewhere in the file.
			String place = frame.functionKnown() ? frame.function() : "code " + frame.code();
			input.append('\n').append(place).append('@').append(frame.file());
		}
		return Sha256.hex(input.toString());
	}

	/** Drops the origin and query string: the same file served from two hosts is still the same file. */
	public static String normalizeFile(String file) {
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
}
