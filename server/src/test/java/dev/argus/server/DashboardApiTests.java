package dev.argus.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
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

/** What the dashboard does with projects, against a real Postgres. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DashboardApiTests {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private ObjectMapper json;

	@Autowired
	private JdbcClient jdbc;

	private MockMvc mvc;
	private JsonNode project;
	private long projectId;

	@BeforeEach
	void createProject() throws Exception {
		mvc = MockMvcBuilders.webAppContextSetup(context).build();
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
}
