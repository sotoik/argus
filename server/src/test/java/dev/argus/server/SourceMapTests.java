package dev.argus.server;

import dev.argus.server.account.AccountStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.util.Random;
import java.util.zip.GZIPInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "argus.limits.sourcemap-megabytes-per-project=1")
class SourceMapTests {

	private static final String MAP = "{\"version\":3,\"sources\":[\"src/main.js\"],\"names\":[],\"mappings\":\"AAAA\"}";

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private AccountStore accounts;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private ObjectMapper json;

	/** The owner in the dashboard. */
	private MockMvc owner;

	/** A build server: no session, no CSRF token. */
	private MockMvc build;

	private long projectId;
	private String key;

	@BeforeEach
	void setUp() throws Exception {
		owner = TestAccounts.signedInMvc(context, accounts);
		build = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
		projectId = json.readTree(owner.perform(post("/api/projects")
				.contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"shop\"}"))
				.andExpect(jsonPath("$.uploadKeySet").value(false))
				.andReturn().getResponse().getContentAsString()).get("id").asLong();
		key = newKey();
	}

	private String newKey() throws Exception {
		return json.readTree(owner.perform(post("/api/projects/{id}/upload-key", projectId))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString()).get("key").asString();
	}

	private ResultActions upload(String key, String release, String file, String map) throws Exception {
		return build.perform(put("/api/sourcemaps/{id}", projectId)
				.param("release", release).param("file", file)
				.header("X-Argus-Upload-Key", key)
				.contentType(MediaType.APPLICATION_JSON).content(map));
	}

	private ResultActions releases() throws Exception {
		return owner.perform(get("/api/projects/{id}/sourcemaps", projectId)).andExpect(status().isOk());
	}

	@Test
	void storesAMapUnderThePathOfTheBuiltFile() throws Exception {
		upload(key, "1.4.2", "https://cdn.example/assets/app.js?v=1", MAP).andExpect(status().isNoContent());

		byte[] stored = jdbc.sql("SELECT content FROM source_maps WHERE project_id = :id AND file = '/assets/app.js'")
				.param("id", projectId).query(byte[].class).single();
		assertThat(new GZIPInputStream(new ByteArrayInputStream(stored)).readAllBytes()).asString().isEqualTo(MAP);
	}

	@Test
	void uploadingTheSameFileAgainReplacesIt() throws Exception {
		upload(key, "1.0", "/app.js", MAP).andExpect(status().isNoContent());
		upload(key, "1.0", "/app.js", MAP).andExpect(status().isNoContent());
		upload(key, "1.0", "/other.js", MAP).andExpect(status().isNoContent());
		upload(key, "1.1", "/app.js", MAP).andExpect(status().isNoContent());

		releases().andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[0].release").value("1.1"))
				.andExpect(jsonPath("$[1].release").value("1.0"))
				.andExpect(jsonPath("$[1].files").value(2));
	}

	@Test
	void keepsOnlyTheNewestReleases() throws Exception {
		for (int i = 1; i <= 12; i++) {
			upload(key, "1." + i, "/app.js", MAP).andExpect(status().isNoContent());
		}

		releases().andExpect(jsonPath("$.length()").value(10))
				.andExpect(jsonPath("$[0].release").value("1.12"))
				.andExpect(jsonPath("$[9].release").value("1.3"));
	}

	@Test
	void onlyTheCurrentUploadKeyWorks() throws Exception {
		String publicKey = json.readTree(owner.perform(get("/api/projects/{id}", projectId))
				.andExpect(jsonPath("$.uploadKeySet").value(true))
				.andExpect(jsonPath("$.uploadKeyHash").doesNotExist())
				.andReturn().getResponse().getContentAsString()).get("publicKey").asString();
		String replacement = newKey();

		upload(key, "1.0", "/app.js", MAP).andExpect(status().isUnauthorized());
		upload(publicKey, "1.0", "/app.js", MAP).andExpect(status().isUnauthorized());
		build.perform(put("/api/sourcemaps/{id}?release=1&file=/a.js", projectId).content(MAP))
				.andExpect(status().isUnauthorized());
		upload(replacement, "1.0", "/app.js", MAP).andExpect(status().isNoContent());
	}

	@Test
	void theKeyIsNotStored() {
		assertThat(jdbc.sql("SELECT upload_key_hash FROM projects WHERE id = :id").param("id", projectId)
				.query(String.class).single()).hasSize(64).isNotEqualTo(key);
	}

	@Test
	void aKeyOpensOnlyItsOwnProject() throws Exception {
		String myKey = key;
		setUp(); // another account with another project

		upload(myKey, "1.0", "/app.js", MAP).andExpect(status().isUnauthorized());
	}

	@Test
	void someoneElsesProjectIsNotFound() throws Exception {
		MockMvc stranger = TestAccounts.signedInMvc(context, accounts);

		stranger.perform(post("/api/projects/{id}/upload-key", projectId)).andExpect(status().isNotFound());
		stranger.perform(get("/api/projects/{id}/sourcemaps", projectId)).andExpect(status().isNotFound());
		upload(key, "1.0", "/app.js", MAP).andExpect(status().isNoContent());
	}

	@Test
	void refusesWhatIsNotASourceMapAndSaysWhy() throws Exception {
		for (String bad : new String[] { "", "not json", "[]", "{\"version\":2,\"sources\":[],\"mappings\":\"\"}",
				"{\"version\":3,\"sections\":[]}", MAP.substring(0, MAP.length() - 1) }) {
			upload(key, "1.0", "/app.js", bad).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.detail").value("Not a version 3 source map"));
		}
		upload(key, " ", "/app.js", MAP).andExpect(status().isBadRequest());
	}

	@Test
	void acceptsMapsLargerThanOtherRequestsButNotEndlessOnes() throws Exception {
		upload(key, "1.0", "/app.js", withContent("x".repeat(2_000_000))).andExpect(status().isNoContent());
		upload(key, "1.0", "/big.js", withContent("x".repeat(SIZE_LIMIT))).andExpect(status().isContentTooLarge());
	}

	private static final int SIZE_LIMIT = 20 * 1024 * 1024;

	@Test
	void aProjectCannotFillTheDatabase() throws Exception {
		// Random text hardly compresses. The limit for this test is 1 MB per project.
		StringBuilder noise = new StringBuilder();
		new Random(1).ints(1_500_000, 'a', 'z' + 1).forEach(c -> noise.append((char) c));
		upload(key, "1.0", "/small.js", MAP).andExpect(status().isNoContent());

		upload(key, "1.1", "/app.js", withContent(noise.toString().repeat(1) + noise.reverse()))
				.andExpect(status().isContentTooLarge());

		releases().andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].release").value("1.0"));
	}

	private static String withContent(String source) {
		return "{\"version\":3,\"sources\":[\"a.js\"],\"sourcesContent\":[\"" + source + "\"],\"mappings\":\"AAAA\"}";
	}
}
