package dev.argus.server;

import dev.argus.server.account.AccountStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The maps in test/resources/sourcemaps are two real builds of the same small shop. In release 2
 * code was added above the bug, so every line moved, and all minified names are different.
 * The frames below are what the browser reports for each.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class StackTranslationTests {

	private static final String RELEASE_1 = frames("r1", "o", 38, "l", 70, "n", 137);
	private static final String RELEASE_2 = frames("r2", "t", 146, "f", 178, "i", 229);

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private AccountStore accounts;

	@Autowired
	private ObjectMapper json;

	private MockMvc mvc;
	private JsonNode project;

	@BeforeEach
	void setUp() throws Exception {
		mvc = TestAccounts.signedInMvc(context, accounts);
		project = read(mvc.perform(post("/api/projects")
				.contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"shop\"}"))
				.andReturn().getResponse().getContentAsString());
	}

	private static String frames(String build, Object... namesAndColumns) {
		StringBuilder frames = new StringBuilder();
		for (int i = 0; i < namesAndColumns.length; i += 2) {
			frames.append(i == 0 ? "" : ",").append("""
					{"function": "%s", "file": "https://shop.example/assets/index-%s.js", "line": 1, "column": %s}
					""".formatted(namesAndColumns[i], build, namesAndColumns[i + 1]));
		}
		return "[" + frames + "]";
	}

	private JsonNode read(String body) {
		return json.readTree(body);
	}

	private void uploadShop(String release, String build) throws Exception {
		try (InputStream map = getClass().getResourceAsStream("/sourcemaps/index-" + build + ".js.map")) {
			upload(release, build, map.readAllBytes());
		}
	}

	private void upload(String release, String build, byte[] map) throws Exception {
		String key = read(mvc.perform(post("/api/projects/{id}/upload-key", project.get("id").asLong()))
				.andReturn().getResponse().getContentAsString()).get("key").asString();
		mvc.perform(put("/api/sourcemaps/{id}", project.get("id").asLong())
				.param("release", release).param("file", "/assets/index-" + build + ".js")
				.header("X-Argus-Upload-Key", key).content(map))
				.andExpect(status().isNoContent());
	}

	private void send(String release, String frames) throws Exception {
		mvc.perform(post("/api/ingest/{id}/events", project.get("id").asLong())
				.header("X-Argus-Key", project.get("publicKey").asString())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"timestamp": "2026-12-22T10:00:00Z", "level": "error", "release": %s,
						 "exception": {"type": "TypeError", "message": "no total", "frames": %s}}
						""".formatted(release == null ? "null" : "\"" + release + "\"", frames)))
				.andExpect(status().is2xxSuccessful());
	}

	private JsonNode issues() throws Exception {
		return read(mvc.perform(get("/api/projects/{id}/issues", project.get("id").asLong()))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("items");
	}

	private JsonNode latestEvent() throws Exception {
		return read(mvc.perform(get("/api/issues/{id}/events", issues().get(0).get("id").asLong()))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get(0);
	}

	@Test
	void showsTheOriginalPlacesAndKeepsTheReport() throws Exception {
		uploadShop("1", "r1");
		send("1", RELEASE_1);

		JsonNode event = latestEvent();
		JsonNode frames = event.get("originalFrames");
		assertThat(frames.size()).isEqualTo(3);
		assertThat(frames.get(0).get("function").asString()).isEqualTo("calculateTotal");
		assertThat(frames.get(0).get("functionKnown").asBoolean()).isTrue();
		assertThat(frames.get(0).get("file").asString()).isEqualTo("src/checkout.js");
		assertThat(frames.get(0).get("line").asInt()).isEqualTo(4);
		assertThat(frames.get(0).get("code").asString()).isEqualTo("return order.cart.total * 1.2;");
		assertThat(frames.get(1).get("function").asString()).isEqualTo("submitOrder");
		// Nothing calls the outermost function, so its name cannot be known.
		assertThat(frames.get(2).get("function").asString()).isEqualTo("n");
		assertThat(frames.get(2).get("functionKnown").asBoolean()).isFalse();

		assertThat(event.get("payload").get("exception").get("frames").get(0).get("function").asString())
				.isEqualTo("o");
		assertThat(issues().get(0).get("culprit").asString()).isEqualTo("calculateTotal (src/checkout.js)");
	}

	@Test
	void theSameBugInTheNextReleaseIsTheSameIssue() throws Exception {
		uploadShop("1", "r1");
		uploadShop("2", "r2");
		send("1", RELEASE_1);
		send("2", RELEASE_2);

		assertThat(issues().size()).isEqualTo(1);
		assertThat(issues().get(0).get("eventCount").asInt()).isEqualTo(2);
	}

	@Test
	void withoutMapsTheyAreTwoIssues() throws Exception {
		send("1", RELEASE_1);
		send("2", RELEASE_2);

		assertThat(issues().size()).isEqualTo(2);
		assertThat(latestEvent().get("originalFrames").isNull()).isTrue();
	}

	@Test
	void anotherOrNoReleaseIsNotTranslated() throws Exception {
		uploadShop("1", "r1");
		send(null, RELEASE_1);
		send("9", RELEASE_1);

		assertThat(issues().size()).isEqualTo(1);
		assertThat(latestEvent().get("originalFrames").isNull()).isTrue();
	}

	@Test
	void framesWithoutAMapStayInPlace() throws Exception {
		uploadShop("1", "r1");
		send("1", """
				[{"function": "send", "file": "https://cdn.example/analytics.js", "line": 1, "column": 5},
				 {"function": "o", "file": "https://shop.example/assets/index-r1.js", "line": 1, "column": 38},
				 {"function": "x", "file": "https://shop.example/assets/index-r1.js"}]
				""");

		JsonNode frames = latestEvent().get("originalFrames");
		assertThat(frames.size()).isEqualTo(3);
		assertThat(frames.get(0).isNull()).isTrue();
		assertThat(frames.get(1).get("file").asString()).isEqualTo("src/checkout.js");
		assertThat(frames.get(2).isNull()).isTrue();
	}

	@Test
	void aBrokenMapDoesNotLoseTheEvent() throws Exception {
		upload("1", "r1", "{\"version\":3,\"sources\":[\"a.js\"],\"mappings\":\"!!\"}".getBytes(StandardCharsets.UTF_8));
		send("1", RELEASE_1);

		assertThat(issues().size()).isEqualTo(1);
		assertThat(latestEvent().get("originalFrames").isNull()).isTrue();
	}

	@Test
	void aPassedFunctionIsNotNamedAfterTheMethodThatRunsIt() throws Exception {
		// items.map(render): the browser reports render and its caller, but not map.
		upload("1", "r1", """
				{"version":3,"sources":["list.js"],"names":[],"mappings":"AAAA,UACM",
				 "sourcesContent":["throw oops\\nitems.map(render)"]}
				""".getBytes(StandardCharsets.UTF_8));
		send("1", frames("r1", "a", 1, "b", 11));

		JsonNode top = latestEvent().get("originalFrames").get(0);
		assertThat(top.get("function").asString()).isEqualTo("a");
		assertThat(top.get("functionKnown").asBoolean()).isFalse();
	}
}
