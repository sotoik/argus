package dev.argus.server;

import dev.argus.server.demo.DemoData;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The server set up as a public demo. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = { "argus.demo.enabled=true", "argus.signup.enabled=false" })
class DemoTests {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private DemoData demo;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private ObjectMapper json;

	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		demo.reset();
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
				.defaultRequest(get("/").cookie(new Cookie("XSRF-TOKEN", "test")).header("X-XSRF-TOKEN", "test"))
				.build();
	}

	private MockHttpSession visitor() throws Exception {
		return (MockHttpSession) mvc.perform(post("/api/auth/demo")).andExpect(status().isNoContent())
				.andReturn().getRequest().getSession(false);
	}

	private JsonNode project(MockHttpSession session) throws Exception {
		return json.readTree(mvc.perform(get("/api/projects").session(session))
				.andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
				.andReturn().getResponse().getContentAsString()).get(0);
	}

	@Test
	void visitorSeesTheSampleData() throws Exception {
		MockHttpSession session = visitor();
		long projectId = project(session).get("id").asLong();

		mvc.perform(get("/api/auth/me").session(session)).andExpect(jsonPath("$.readOnly").value(true));
		mvc.perform(get("/api/projects/{id}/issues", projectId).session(session))
				.andExpect(jsonPath("$.total").value(6))
				.andExpect(jsonPath("$.items[0].eventCount").value(24));
		mvc.perform(get("/api/projects/{id}/issues?status=RESOLVED", projectId).session(session))
				.andExpect(jsonPath("$.total").value(1));
	}

	@Test
	void theNewestSampleHasATranslatedStackTrace() throws Exception {
		MockHttpSession session = visitor();
		long projectId = project(session).get("id").asLong();
		long issueId = json.readTree(mvc.perform(get("/api/projects/{id}/issues", projectId).session(session))
				.andExpect(jsonPath("$.items[0].culprit").value("renderSummary (src/checkout.js)"))
				.andReturn().getResponse().getContentAsString()).get("items").get(0).get("id").asLong();

		mvc.perform(get("/api/issues/{id}/events", issueId).session(session))
				.andExpect(jsonPath("$[0].payload.exception.frames[0].function").value("a"))
				.andExpect(jsonPath("$[0].originalFrames[0].code").value("const total = cart.summary.total;"))
				.andExpect(jsonPath("$[0].originalFrames[1].function").value("updateCart"))
				.andExpect(jsonPath("$[0].originalFrames[2].file").value("src/main.js"));
		mvc.perform(get("/api/projects/{id}/sourcemaps", projectId).session(session))
				.andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].release").value("2.4.0"));
	}

	@Test
	void visitorCannotChangeAnything() throws Exception {
		MockHttpSession session = visitor();
		long projectId = project(session).get("id").asLong();
		long issueId = jdbc.sql("SELECT min(id) FROM issues").query(Long.class).single();

		mvc.perform(post("/api/projects").session(session)
				.contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"x\"}")).andExpect(status().isForbidden());
		mvc.perform(patch("/api/projects/{id}", projectId).session(session)
				.contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"x\"}")).andExpect(status().isForbidden());
		mvc.perform(patch("/api/issues/{id}", issueId).session(session)
				.contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"RESOLVED\"}"))
				.andExpect(status().isForbidden());
		mvc.perform(post("/api/projects/{id}/upload-key", projectId).session(session)).andExpect(status().isForbidden());
		mvc.perform(delete("/api/projects/{id}", projectId).session(session)).andExpect(status().isForbidden());
	}

	@Test
	void resetRemovesWhatVisitorsSentAndKeepsTheProject() throws Exception {
		JsonNode before = project(visitor());
		mvc.perform(post("/api/ingest/{id}/events", before.get("id").asLong())
				.header("X-Argus-Key", before.get("publicKey").asString())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"level\": \"error\", \"exception\": {\"type\": \"Error\", \"message\": \"from a visitor\"}}"))
				.andExpect(status().isAccepted());
		assertThat(issues()).isEqualTo(7);

		demo.reset();

		assertThat(issues()).isEqualTo(6);
		assertThat(project(visitor())).isEqualTo(before);
	}

	private long issues() {
		return jdbc.sql("SELECT count(*) FROM issues").query(Long.class).single();
	}

	@Test
	void theDemoAccountHasNoWorkingPassword() throws Exception {
		mvc.perform(post("/api/auth/login").param("email", DemoData.EMAIL).param("password", "!"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void signUpIsClosed() throws Exception {
		mvc.perform(get("/api/auth/options"))
				.andExpect(jsonPath("$.signup").value(false)).andExpect(jsonPath("$.demo").value(true));
		mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"ann@example.com\", \"password\": \"long enough\"}"))
				.andExpect(status().isForbidden());
	}
}
