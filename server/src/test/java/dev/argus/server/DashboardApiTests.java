package dev.argus.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import dev.argus.server.account.AccountStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What the dashboard does with projects and the issue list, against a real Postgres. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DashboardApiTests {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private AccountStore accounts;

	@Autowired
	private ObjectMapper json;

	@Autowired
	private JdbcClient jdbc;

	private MockMvc mvc;
	private JsonNode project;
	private long projectId;

	@BeforeEach
	void createProject() throws Exception {
		mvc = TestAccounts.signedInMvc(context, accounts);
		project = newProject("shop");
		projectId = project.get("id").asLong();
	}

	private JsonNode newProject(String name) throws Exception {
		return json.readTree(mvc.perform(post("/api/projects")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\": \"" + name + "\"}"))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString());
	}

	/** The function name keeps issues apart: same type and file, different culprit. */
	private void send(JsonNode target, String message, String function) throws Exception {
		mvc.perform(post("/api/ingest/{id}/events", target.get("id").asLong())
				.header("X-Argus-Key", target.get("publicKey").asString())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"level": "error", "exception": {"type": "Error", "message": "%s",
						 "frames": [{"function": "%s", "file": "/app.js", "line": 1, "column": 1}]}}
						""".formatted(message, function)))
				.andExpect(status().isAccepted());
	}

	private ResultActions search(String q) throws Exception {
		return mvc.perform(get("/api/projects/{id}/issues", projectId).param("q", q)).andExpect(status().isOk());
	}

	private ResultActions rename(long id, String body) throws Exception {
		return mvc.perform(patch("/api/projects/{id}", id).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	@Test
	void renamingKeepsTheKey() throws Exception {
		rename(projectId, "{\"name\": \"  web shop \"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value("web shop"));

		mvc.perform(get("/api/projects/{id}", projectId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value("web shop"))
				.andExpect(jsonPath("$.publicKey").value(project.get("publicKey").asString()));
	}

	@Test
	void renamingToABlankNameIsRejected() throws Exception {
		rename(projectId, "{\"name\": \"  \"}").andExpect(status().isBadRequest());
	}

	@Test
	void deletingAProjectRemovesItsIssuesAndEventsAndNothingElse() throws Exception {
		JsonNode other = newProject("other");
		send(project, "boom", "save");
		send(other, "boom", "save");

		mvc.perform(delete("/api/projects/{id}", projectId)).andExpect(status().isNoContent());

		mvc.perform(get("/api/projects/{id}", projectId)).andExpect(status().isNotFound());
		assertThat(rowsFor("issues", projectId)).isZero();
		assertThat(rowsFor("events", projectId)).isZero();
		assertThat(rowsFor("issues", other.get("id").asLong())).isEqualTo(1);
		assertThat(rowsFor("events", other.get("id").asLong())).isEqualTo(1);
	}

	private long rowsFor(String table, long project) {
		return jdbc.sql("SELECT count(*) FROM " + table + " WHERE project_id = :id")
				.param("id", project).query(Long.class).single();
	}

	@Test
	void unknownProjectIsNotFound() throws Exception {
		mvc.perform(get("/api/projects/999999")).andExpect(status().isNotFound());
		rename(999999, "{\"name\": \"x\"}").andExpect(status().isNotFound());
		mvc.perform(delete("/api/projects/999999")).andExpect(status().isNotFound());
	}

	@Test
	void searchMatchesTitleOrCulpritIgnoringCase() throws Exception {
		send(project, "Payment timed out", "checkout");
		send(project, "Image missing", "renderGallery");

		search("PAYMENT").andExpect(jsonPath("$.total").value(1))
				.andExpect(jsonPath("$.items[0].title").value("Error: Payment timed out"));
		search("gallery").andExpect(jsonPath("$.total").value(1))
				.andExpect(jsonPath("$.items[0].title").value("Error: Image missing"));
		search("nothing like this").andExpect(jsonPath("$.total").value(0));
	}

	@Test
	void searchTreatsWildcardsAsPlainText() throws Exception {
		send(project, "Disk 100% full!", "load_user");
		send(project, "Disk 100 of 200 full", "loadXuser");

		search("100%").andExpect(jsonPath("$.total").value(1));
		search("load_user").andExpect(jsonPath("$.total").value(1));
		search("full!").andExpect(jsonPath("$.total").value(1));
	}

	@Test
	void searchCombinesWithTheStatusFilter() throws Exception {
		send(project, "Payment timed out", "checkout");

		mvc.perform(get("/api/projects/{id}/issues?status=RESOLVED&q=payment", projectId))
				.andExpect(jsonPath("$.total").value(0));
		mvc.perform(get("/api/projects/{id}/issues?status=UNRESOLVED&q=payment", projectId))
				.andExpect(jsonPath("$.total").value(1));
	}

	@Test
	void issuesComeInPagesNewestFirst() throws Exception {
		send(project, "first", "a");
		send(project, "second", "b");
		send(project, "third", "c");

		mvc.perform(get("/api/projects/{id}/issues?size=2", projectId))
				.andExpect(jsonPath("$.total").value(3))
				.andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[0].title").value("Error: third"));
		mvc.perform(get("/api/projects/{id}/issues?size=2&page=1", projectId))
				.andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].title").value("Error: first"));
	}

	@Test
	void outOfRangePagingIsRejected() throws Exception {
		mvc.perform(get("/api/projects/{id}/issues?page=-1", projectId)).andExpect(status().isBadRequest());
		mvc.perform(get("/api/projects/{id}/issues?size=101", projectId)).andExpect(status().isBadRequest());
	}
}
