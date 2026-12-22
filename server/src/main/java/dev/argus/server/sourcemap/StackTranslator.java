package dev.argus.server.sourcemap;

import dev.argus.server.event.EventPayload.Frame;
import dev.argus.server.event.OriginalFrame;
import dev.argus.server.ingest.Fingerprinter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Turns the frames of a minified stack trace into places in the original source code. */
@Component
public class StackTranslator {

	private static final Logger log = LoggerFactory.getLogger(StackTranslator.class);

	/** The rest of a deep stack is rarely looked at. */
	static final int MAX_FRAMES = 20;

	private static final int MAX_CODE_LENGTH = 200;

	/** A call at the start of the text: {@code name(}, also {@code await name(}, {@code new Name<T>(} or {@code name?.(}. */
	private static final Pattern CALL = Pattern
			.compile("^(?:(?:await|new)\\s+)*([\\p{L}_$][\\p{L}\\p{N}_$]{0,199})(?:<[^()]{0,200}>)?(?:\\?\\.)?\\s?\\(");

	private final SourceMapCache maps;

	public StackTranslator(SourceMapCache maps) {
		this.maps = maps;
	}

	/**
	 * One entry per frame, null where a frame could not be translated. Empty when nothing could,
	 * for example without a release or uploaded maps. Never throws: a broken map must not cost us the event.
	 */
	public List<OriginalFrame> translate(long projectId, String release, List<Frame> frames) {
		if (release == null || release.isBlank() || frames == null || frames.isEmpty()) {
			return List.of();
		}
		try {
			List<Frame> top = frames.subList(0, Math.min(MAX_FRAMES, frames.size()));
			Map<String, SourceMap> byFile = maps.find(projectId, release,
					top.stream().map(StackTranslator::builtFile).collect(Collectors.toSet()));
			return byFile.isEmpty() ? List.of() : translate(top, frames.size(), byFile);
		}
		catch (RuntimeException e) {
			log.warn("Could not translate a stack trace of project {}, release {}", projectId, release, e);
			return List.of();
		}
	}

	private static List<OriginalFrame> translate(List<Frame> frames, int size, Map<String, SourceMap> byFile) {
		List<Located> located = new ArrayList<>();
		for (Frame frame : frames) {
			SourceMap map = byFile.get(builtFile(frame));
			located.add(map == null || frame.line() == null || frame.column() == null ? null
					: Located.find(map, frame));
		}
		List<OriginalFrame> result = new ArrayList<>();
		for (int i = 0; i < size; i++) {
			Located at = i < located.size() ? located.get(i) : null;
			if (at == null) {
				result.add(null);
				continue;
			}
			String minified = frames.get(i).function();
			String name = i + 1 < located.size() ? calledName(located.get(i + 1), minified) : null;
			result.add(new OriginalFrame(name != null ? name : minified, name != null, at.position.file(),
					at.position.line(), at.position.column(), at.code()));
		}
		return result.stream().allMatch(Objects::isNull) ? List.of() : result;
	}

	/**
	 * A map knows positions, not which function they are in. But the next frame is the caller, and
	 * its position is the call itself, so the original source has the function's name there:
	 *
	 *   et  index.js:2:2792      -> checkout.js:3    return order.cart.total * 1.2;
	 *   nt  index.js:2:2850      -> checkout.js:7    calculateTotal(order);      <- "et" is calculateTotal
	 */
	private static String calledName(Located caller, String minified) {
		if (caller == null || caller.line == null || minified == null || minified.contains("<anonymous>")) {
			return null;
		}
		int start = caller.position.column() - 1;
		if (start > caller.line.length()) {
			return null;
		}
		Matcher call = CALL.matcher(caller.line.substring(start));
		if (!call.find()) {
			return null;
		}
		String name = call.group(1);
		// items.map(render) looks like a call of "map", while the frame is render: the browser's own
		// functions are missing from the stack. Property names are not minified, so they have to match.
		boolean isMethod = caller.line.substring(0, start).stripTrailing().endsWith(".");
		return !isMethod || name.equals(minified.substring(minified.lastIndexOf('.') + 1)) ? name : null;
	}

	private static String builtFile(Frame frame) {
		return Fingerprinter.normalizeFile(frame.file());
	}

	private record Located(SourceMap.Position position, String line) {

		static Located find(SourceMap map, Frame frame) {
			SourceMap.Position position = map.find(frame.line(), frame.column());
			return position == null ? null
					: new Located(position, map.sourceLine(position.source(), position.line()));
		}

		String code() {
			if (line == null) {
				return null;
			}
			String code = line.strip();
			return code.length() > MAX_CODE_LENGTH ? code.substring(0, MAX_CODE_LENGTH) : code;
		}
	}
}
