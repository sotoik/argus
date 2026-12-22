package dev.argus.server.sourcemap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Keeps recently used maps decoded. Reading a large one takes a noticeable moment, and
 * errors of one release tend to arrive together.
 */
@Component
class SourceMapCache {

	private static final Logger log = LoggerFactory.getLogger(SourceMapCache.class);

	/** Uploading a file again keeps its id, so the time is part of the key. */
	private record Key(long id, Instant uploadedAt) {
	}

	private final SourceMapStore store;
	private final ObjectMapper json;
	private final long maxWeight;

	/** Least recently used first. A broken map is remembered as empty, so it is not tried for every event. */
	private final LinkedHashMap<Key, Optional<SourceMap>> cached = new LinkedHashMap<>(16, 0.75f, true);
	private long weight;

	@Autowired
	SourceMapCache(SourceMapStore store, ObjectMapper json) {
		this(store, json, Runtime.getRuntime().maxMemory() / 8);
	}

	SourceMapCache(SourceMapStore store, ObjectMapper json, long maxWeight) {
		this.store = store;
		this.json = json;
		this.maxWeight = maxWeight;
	}

	/** The maps of those built files that have one. */
	Map<String, SourceMap> find(long projectId, String release, Collection<String> files) {
		Map<String, SourceMap> found = new HashMap<>();
		for (SourceMapStore.Entry entry : store.find(projectId, release, files)) {
			get(entry).ifPresent(map -> found.put(entry.file(), map));
		}
		return found;
	}

	/** One at a time on purpose: decoding several large maps at once could use up the memory. */
	private synchronized Optional<SourceMap> get(SourceMapStore.Entry entry) {
		Key key = new Key(entry.id(), entry.uploadedAt());
		Optional<SourceMap> map = cached.get(key);
		if (map == null) {
			map = load(entry);
			cached.put(key, map);
			weight += weightOf(map);
			removeOldest();
		}
		return map;
	}

	private Optional<SourceMap> load(SourceMapStore.Entry entry) {
		Optional<byte[]> content = store.content(entry.id());
		try {
			return content.map(bytes -> SourceMap.parse(json, bytes));
		}
		catch (RuntimeException e) {
			log.warn("Source map {} ({}) cannot be used: {}", entry.id(), entry.file(), e.getMessage());
			return Optional.empty();
		}
	}

	/** The newest always stays, even when it is over the limit alone. */
	private void removeOldest() {
		Iterator<Optional<SourceMap>> oldest = cached.values().iterator();
		while (weight > maxWeight && cached.size() > 1) {
			weight -= weightOf(oldest.next());
			oldest.remove();
		}
	}

	private static long weightOf(Optional<SourceMap> map) {
		return 200 + map.map(SourceMap::weight).orElse(0L);
	}

	synchronized int size() {
		return cached.size();
	}
}
