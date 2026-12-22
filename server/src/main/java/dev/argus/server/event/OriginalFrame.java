package dev.argus.server.event;

/**
 * Where a stack frame is in the source code somebody wrote, before the build changed it.
 *
 * @param function      the name to show; still the minified one when {@code functionKnown} is false
 * @param functionKnown source maps translate positions, and a function's name only sometimes follows from that
 * @param file          like {@code src/checkout.js}
 * @param code          that line of the source, when the map includes it
 */
public record OriginalFrame(String function, boolean functionKnown, String file, int line, int column, String code) {
}
