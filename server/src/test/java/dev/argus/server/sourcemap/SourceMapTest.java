package dev.argus.server.sourcemap;

import dev.argus.server.sourcemap.SourceMap.Position;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceMapTest {

	private static final ObjectMapper JSON = JsonMapper.builder().build();

	private static SourceMap map(String mappings) {
		return parse("""
				{"version": 3, "sources": ["../../src/a.js", "webpack://shop/./src/b.js?x"], "names": ["first"],
				 "sourcesContent": ["one\\r\\ntwo\\nthree", null], "mappings": "%s"}
				""".formatted(mappings));
	}

	private static SourceMap parse(String json) {
		return SourceMap.parse(JSON, json.getBytes(StandardCharsets.UTF_8));
	}

	/** The expected places come from the stack trace of the built file and its original source. */
	@Test
	void readsARealBuild() throws IOException {
		try (InputStream file = getClass().getResourceAsStream("/sourcemaps/index-r1.js.map")) {
			SourceMap map = SourceMap.parse(JSON, file.readAllBytes());

			Position crash = map.find(1, 38);
			assertThat(crash.file()).isEqualTo("src/checkout.js");
			assertThat(map.sourceLine(crash.source(), crash.line())).isEqualTo("  return order.cart.total * 1.2;");
			assertThat(map.find(1, 70)).isEqualTo(
					new Position(crash.source(), "src/checkout.js", 8, 17, "calculateTotal"));
			assertThat(map.find(1, 137).file()).isEqualTo("src/main.js");
		}
	}

	@Test
	void numbersAreDifferencesAndColumnsRestartOnEveryLine() {
		// [0,0,0,0,0] [8,0,1,2] / nothing / [4,1,-1,-2]
		SourceMap map = map("AAAAA,QACE;;ICDF");

		assertThat(map.find(1, 1)).isEqualTo(new Position(0, "src/a.js", 1, 1, "first"));
		assertThat(map.find(1, 8)).isEqualTo(new Position(0, "src/a.js", 1, 1, "first"));
		assertThat(map.find(1, 9)).isEqualTo(new Position(0, "src/a.js", 2, 3, null));
		assertThat(map.find(1, 5000).line()).isEqualTo(2);
		assertThat(map.find(2, 1)).isNull();
		assertThat(map.find(3, 4)).isNull();
		assertThat(map.find(3, 5)).isEqualTo(new Position(1, "src/b.js", 1, 1, null));
	}

	@Test
	void codeWithoutASourceIsNotGivenToItsNeighbour() {
		SourceMap map = map("AAAA,I"); // from column 4 on: added by the bundler

		assertThat(map.find(1, 4)).isNotNull();
		assertThat(map.find(1, 5)).isNull();
	}

	@Test
	void placesOutsideTheFileAreUnknown() {
		SourceMap map = map("AAAA");

		assertThat(map.find(0, 1)).isNull();
		assertThat(map.find(1, 0)).isNull();
		assertThat(map.find(2, 1)).isNull();
		assertThat(map.find(Integer.MAX_VALUE, Integer.MAX_VALUE)).isNull();
		assertThat(map("").find(1, 1)).isNull();
	}

	@Test
	void sourceLinesWorkWithAnyLineEndingAndMayBeMissing() {
		SourceMap map = map("AAAA");

		assertThat(map.sourceLine(0, 1)).isEqualTo("one");
		assertThat(map.sourceLine(0, 3)).isEqualTo("three");
		assertThat(map.sourceLine(0, 4)).isNull();
		assertThat(map.sourceLine(1, 1)).isNull();
		assertThat(map.sourceLine(7, 1)).isNull();
	}

	@Test
	void indexesThatPointNowhereAreIgnored() {
		SourceMap map = map("AEAAC"); // source 2 of 2, name 1 of 1

		assertThat(map.find(1, 1)).isNull();
	}

	@ParameterizedTest
	@ValueSource(strings = { "A!AA", "AA", "AAAAAA", "g", "gggggggggA", "IAAA,JAAA" })
	void refusesBrokenMappings(String mappings) {
		assertThatThrownBy(() -> map(mappings)).isInstanceOf(IllegalArgumentException.class);
	}
}
