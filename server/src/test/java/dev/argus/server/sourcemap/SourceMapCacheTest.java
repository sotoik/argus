package dev.argus.server.sourcemap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SourceMapCacheTest {

	private static final byte[] MAP = "{\"version\":3,\"sources\":[\"a.js\"],\"mappings\":\"AAAA\"}"
			.getBytes(StandardCharsets.UTF_8);

	private final SourceMapStore store = mock(SourceMapStore.class);

	@BeforeEach
	void everyMapExists() {
		when(store.content(anyLong())).thenReturn(Optional.of(MAP));
	}

	private SourceMapCache cache(long maxWeight) {
		return new SourceMapCache(store, JsonMapper.builder().build(), maxWeight);
	}

	private boolean find(SourceMapCache cache, long id, Instant uploadedAt) {
		when(store.find(anyLong(), any(), any()))
				.thenReturn(List.of(new SourceMapStore.Entry(id, "/a.js", uploadedAt)));
		return cache.find(1, "1.0", Set.of("/a.js")).containsKey("/a.js");
	}

	@Test
	void decodesAMapOnceUntilItIsUploadedAgain() {
		SourceMapCache cache = cache(1_000_000);

		assertThat(find(cache, 1, Instant.EPOCH)).isTrue();
		assertThat(find(cache, 1, Instant.EPOCH)).isTrue();
		verify(store, times(1)).content(1);

		assertThat(find(cache, 1, Instant.EPOCH.plusSeconds(1))).isTrue();
		verify(store, times(2)).content(1);
	}

	@Test
	void aBrokenMapIsNotTriedAgainForEveryEvent() {
		when(store.content(1)).thenReturn(Optional.of("{\"mappings\":\"!\"}".getBytes(StandardCharsets.UTF_8)));
		SourceMapCache cache = cache(1_000_000);

		assertThat(find(cache, 1, Instant.EPOCH)).isFalse();
		assertThat(find(cache, 1, Instant.EPOCH)).isFalse();
		verify(store, times(1)).content(1);
	}

	@Test
	void dropsTheLeastRecentlyUsedMapsWhenFull() {
		SourceMapCache cache = cache(700); // fits two of these

		find(cache, 1, Instant.EPOCH);
		find(cache, 2, Instant.EPOCH);
		find(cache, 1, Instant.EPOCH);
		find(cache, 3, Instant.EPOCH);

		assertThat(cache.size()).isEqualTo(2);
		find(cache, 1, Instant.EPOCH);
		verify(store, times(1)).content(1);
		find(cache, 2, Instant.EPOCH);
		verify(store, times(2)).content(2);
	}
}
