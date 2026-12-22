package dev.argus.server;

import dev.argus.server.ingest.IngestController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import dev.argus.server.account.AccountStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** End to end against a real Postgres: create project, send events, read them back as issues. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class IngestFlowTests {

	private static final String EVENT = """
			{
			  "timestamp": "2026-12-22T10:00:00.000Z",
			  "level": "error",
			  "platform": "browser",
			  "release": "1.0.0",
			  "exception": {
			    "type": "TypeError",
			    "message": "%s",
			    "frames": [
			      {"function": "render", "file": "https://app.example/assets/app.js", "line": %d, "column": 5},
			      {"function": "main", "file": "https://app.example/assets/app.js", "line": 90, "column": 1}
			    ]
			  },
			  "breadcrumbs": [{"timestamp": "2026-12-22T09:59:59.000Z", "category": "ui.click", "message": "button#save"}],
			  "tags": {"plan": "free"},
			  "request": {"url": "https://app.example/settings", "userAgent": "test"},
			  "somethingTheServerDoesNotKnowYet": true
			}
			""";

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private AccountStore accounts;

	@Autowired
	private ObjectMapper json;

	private MockMvc mvc;
	private long projectId;
	private String key;

	@BeforeEach
	void createProject() throws Exception {
		mvc = TestAccounts.signedInMvc(context, accounts);
		JsonNode project = json.readTree(mvc.perform(post("/api/projects")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\": \"demo\"}"))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString());
		projectId = project.get("id").asLong();
		key = project.get("publicKey").asString();
	}

	private void send(String message, int line) throws Exception {
		mvc.perform(post("/api/ingest/{id}/events", projectId)
				.header(IngestController.KEY_HEADER, key)
				.contentType(MediaType.APPLICATION_JSON)
				.content(EVENT.formatted(message, line)))
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.id").isNotEmpty());
	}

	@Test
	void repeatedErrorBecomesOneIssueWithManyEvents() throws Exception {
		send("x is undefined", 10);
		send("y is undefined", 12);

		JsonNode issues = json.readTree(mvc.perform(get("/api/projects/{id}/issues", projectId))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString()).get("items");

		assertThat(issues).hasSize(1);
		JsonNode issue = issues.get(0);
		assertThat(issue.get("eventCount").asLong()).isEqualTo(2);
		assertThat(issue.get("title").asString()).isEqualTo("TypeError: x is undefined");
		assertThat(issue.get("culprit").asString()).isEqualTo("render (/assets/app.js)");
		assertThat(issue.get("status").asString()).isEqualTo("UNRESOLVED");

		mvc.perform(get("/api/issues/{id}/events", issue.get("id").asLong()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[0].payload.exception.frames[0].function").value("render"))
				.andExpect(jsonPath("$[0].payload.breadcrumbs[0].category").value("ui.click"))
				.andExpect(jsonPath("$[0].payload.tags.plan").value("free"));
	}

	@Test
	void resolvedIssueReopensWhenTheErrorComesBack() throws Exception {
		send("boom", 10);
		long issueId = json.readTree(mvc.perform(get("/api/projects/{id}/issues", projectId))
				.andReturn().getResponse().getContentAsString()).get("items").get(0).get("id").asLong();

		mvc.perform(patch("/api/issues/{id}", issueId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\": \"RESOLVED\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("RESOLVED"));
		mvc.perform(get("/api/projects/{id}/issues?status=UNRESOLVED", projectId))
				.andExpect(jsonPath("$.total").value(0));

		send("boom", 10);

		mvc.perform(get("/api/issues/{id}", issueId))
				.andExpect(jsonPath("$.status").value("UNRESOLVED"))
				.andExpect(jsonPath("$.eventCount").value(2));
	}

	@Test
	void wrongOrMissingKeyIsRejected() throws Exception {
		mvc.perform(post("/api/ingest/{id}/events", projectId)
				.header(IngestController.KEY_HEADER, "not-the-key")
				.contentType(MediaType.APPLICATION_JSON)
				.content(EVENT.formatted("boom", 1)))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/api/ingest/{id}/events", projectId)
				.contentType(MediaType.APPLICATION_JSON)
				.content(EVENT.formatted("boom", 1)))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/api/ingest/{id}/events", 999999)
				.header(IngestController.KEY_HEADER, key)
				.contentType(MediaType.APPLICATION_JSON)
				.content(EVENT.formatted("boom", 1)))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void malformedEventIsRejected() throws Exception {
		mvc.perform(post("/api/ingest/{id}/events", projectId)
				.header(IngestController.KEY_HEADER, key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"level\": \"error\"}"))
				.andExpect(status().isBadRequest());
		mvc.perform(post("/api/ingest/{id}/events", projectId)
				.header(IngestController.KEY_HEADER, key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"level\": \"shouting\", \"exception\": {\"type\": \"Error\"}}"))
				.andExpect(status().isBadRequest());
	}
}
