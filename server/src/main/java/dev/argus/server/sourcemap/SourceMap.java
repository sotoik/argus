package dev.argus.server.sourcemap;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.List;

/**
 * A decoded version 3 source map: answers "what was at this place before the build?"
 *
 * The map's "mappings" string describes the built file line by line. Lines are separated
 * by ";" and the segments of a line by ",". A segment is 1, 4 or 5 numbers:
 *
 *   1. column in the built file
 *   2. index into "sources"
 *   3. line in that source
 *   4. column in that source
 *   5. index into "names"
 *
 * Every number is the difference from the previous one of its kind, which keeps them
 * small. Only the first starts again at 0 on each line. A segment with just the first
 * number marks code that comes from no source, such as helpers added by the bundler.
 *
 * Specification: https://tc39.es/ecma426/
 */
final class SourceMap {

	/** Real maps of 20 MB stay well below this. It stops a hostile one from using up the memory. */
	private static final int MAX_SEGMENTS = 3_000_000;

	/** Numbers stored per segment, in the order above. -1 where a segment has no such number. */
	private static final int WIDTH = 5;

	/** Lines and columns count from 1, like in a stack trace. {@code name} is often null. */
	record Position(int source, String file, int line, int column, String name) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	private record Json(String sourceRoot, List<String> sources, List<String> sourcesContent, List<String> names,
			String mappings) {
	}

	private final Json json;
	private int[] segments = new int[1024 * WIDTH];
	private int segmentCount;
	/** Index of the first segment of each line, plus one entry for the end. */
	private int[] lineStarts = new int[16];
	private int lineCount;

	private SourceMap(Json json) {
		this.json = json;
		decode(json.mappings());
		segments = Arrays.copyOf(segments, segmentCount * WIDTH);
	}

	/** Throws a RuntimeException when the content is not a usable map. */
	static SourceMap parse(ObjectMapper mapper, byte[] content) {
		return new SourceMap(mapper.readValue(content, Json.class));
	}

	/** The original position of a place in the built file, or null when the map does not cover it. */
	Position find(int line, int column) {
		if (line < 1 || line > lineCount || column < 1) {
			return null;
		}
		// The segment that starts at the column or is the last one before it.
		int low = lineStarts[line - 1];
		int high = lineStarts[line] - 1;
		int found = -1;
		while (low <= high) {
			int middle = (low + high) >>> 1;
			if (segments[middle * WIDTH] <= column - 1) {
				found = middle;
				low = middle + 1;
			}
			else {
				high = middle - 1;
			}
		}
		if (found < 0) {
			return null;
		}
		int at = found * WIDTH;
		int source = segments[at + 1];
		String file = file(source);
		if (file == null) {
			return null;
		}
		int name = segments[at + 4];
		return new Position(source, file, segments[at + 2] + 1, segments[at + 3] + 1, item(json.names(), name));
	}

	/** A line of the original source, or null when the map does not include the source. */
	String sourceLine(int source, int line) {
		String content = item(json.sourcesContent(), source);
		if (content == null) {
			return null;
		}
		int start = 0;
		for (int i = 1; i < line; i++) {
			start = content.indexOf('\n', start) + 1;
			if (start == 0) {
				return null;
			}
		}
		int end = content.indexOf('\n', start);
		String text = content.substring(start, end < 0 ? content.length() : end);
		return text.endsWith("\r") ? text.substring(0, text.length() - 1) : text;
	}

	/** Rough size in memory, for the cache. */
	long weight() {
		long text = 0;
		for (List<String> strings : Arrays.asList(json.sources(), json.sourcesContent(), json.names())) {
			if (strings != null) {
				for (String s : strings) {
					text += 48 + (s == null ? 0 : s.length());
				}
			}
		}
		return text + json.mappings().length() + 4L * segments.length;
	}

	/**
	 * Build tools write paths relative to the built file, like "../../src/checkout.js". The dots
	 * depend on the output folder and say nothing about the project, so they are dropped.
	 */
	private String file(int source) {
		String path = item(json.sources(), source);
		if (path == null) {
			return null;
		}
		String root = json.sourceRoot();
		if (root != null && !root.isEmpty()) {
			path = root.endsWith("/") ? root + path : root + "/" + path;
		}
		path = path.replaceFirst("^[a-zA-Z][a-zA-Z0-9+.-]*://[^/]*/", "").replaceFirst("[?#].*$", "");
		return path.replaceFirst("^(\\.{0,2}/)+", "");
	}

	private static String item(List<String> list, int index) {
		return list == null || index < 0 || index >= list.size() ? null : list.get(index);
	}

	private void decode(String mappings) {
		int[] previous = new int[WIDTH];
		int[] fields = new int[WIDTH];
		int count = 0;
		int i = 0;
		startLine();
		while (i < mappings.length()) {
			char c = mappings.charAt(i);
			if (c == ',' || c == ';') {
				addSegment(fields, count, previous);
				count = 0;
				i++;
				if (c == ';') {
					startLine();
					previous[0] = 0;
				}
				continue;
			}
			// One number: base 64 digits of 5 bits, lowest first. The 6th bit says that another
			// digit follows. The lowest bit of the result is the sign.
			long value = 0;
			int shift = 0;
			int digit;
			do {
				if (i == mappings.length() || shift > 30) {
					throw new IllegalArgumentException("Broken number in mappings");
				}
				digit = base64(mappings.charAt(i++));
				value |= (long) (digit & 31) << shift;
				shift += 5;
			}
			while ((digit & 32) != 0);
			if (count == WIDTH) {
				throw new IllegalArgumentException("Segment with more than 5 numbers");
			}
			fields[count++] = (int) ((value & 1) == 0 ? value >> 1 : -(value >> 1));
		}
		addSegment(fields, count, previous);
		startLine(); // the end of the last line
		lineCount--;
	}

	private void startLine() {
		if (lineCount == lineStarts.length) {
			lineStarts = Arrays.copyOf(lineStarts, lineCount * 2);
		}
		lineStarts[lineCount++] = segmentCount;
	}

	private void addSegment(int[] fields, int count, int[] previous) {
		if (count == 0) {
			return; // an empty line, or a stray comma
		}
		if (count != 1 && count != 4 && count != 5) {
			throw new IllegalArgumentException("Segment with " + count + " numbers");
		}
		if (fields[0] < 0) {
			throw new IllegalArgumentException("Segments are not in order"); // the search depends on it
		}
		if (segmentCount == MAX_SEGMENTS) {
			throw new IllegalArgumentException("Too many segments");
		}
		int at = segmentCount++ * WIDTH;
		if (at == segments.length) {
			segments = Arrays.copyOf(segments, segments.length * 2);
		}
		for (int field = 0; field < WIDTH; field++) {
			if (field < count) {
				previous[field] += fields[field];
			}
			segments[at + field] = field < count ? previous[field] : -1;
		}
	}

	private static int base64(char c) {
		if (c >= 'A' && c <= 'Z') {
			return c - 'A';
		}
		if (c >= 'a' && c <= 'z') {
			return c - 'a' + 26;
		}
		if (c >= '0' && c <= '9') {
			return c - '0' + 52;
		}
		if (c == '+') {
			return 62;
		}
		if (c == '/') {
			return 63;
		}
		throw new IllegalArgumentException("Not a base 64 character in mappings");
	}
}
