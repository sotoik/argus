package dev.argus.server;

import dev.argus.server.account.AccountStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The limits as a client sees them, set low so the tests reach them quickly. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
		"argus.limits.ingest-per-minute=2",
		"argus.limits.logins-per-15-minutes=2",
		"argus.limits.signups-per-hour=2" })
class RateLimitTests {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private AccountStore accounts;

	@Autowired
	private ObjectMapper json;

	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = TestAccounts.signedInMvc(context, accounts);
	}

	static RequestPostProcessor from(String address) {
		return request -> {
			request.setRemoteAddr(address);
			return request;
		};
	}

	private JsonNode newProject() throws Exception {
		return json.readTree(mvc.perform(post("/api/projects")
				.contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"shop\"}"))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString());
	}

	private ResultActions send(JsonNode project, String key, String message) throws Exception {
		return mvc.perform(post("/api/ingest/{id}/events", project.get("id").asLong())
				.header("Origin", "https://shop.example")
				.header("X-Argus-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"level\": \"error\", \"exception\": {\"type\": \"Error\", \"message\": \"" + message + "\"}}"));
	}

	@Test
	void aFloodedProjectIsLimitedAndOthersAreNot() throws Exception {
		JsonNode flooded = newProject();
		String key = flooded.get("publicKey").asString();
		send(flooded, "wrong-key", "boom").andExpect(status().isUnauthorized());
		send(flooded, "wrong-key", "boom").andExpect(status().isUnauthorized());

		send(flooded, key, "boom").andExpect(status().isAccepted());
		send(flooded, key, "boom").andExpect(status().isAccepted());
		send(flooded, key, "boom").andExpect(status().isTooManyRequests())
				.andExpect(header().exists("Retry-After"))
				.andExpect(header().string("Access-Control-Expose-Headers", "Retry-After"));

		mvc.perform(get("/api/projects/{id}/issues", flooded.get("id").asLong()))
				.andExpect(jsonPath("$.items[0].eventCount").value(2));
		JsonNode other = newProject();
		send(other, other.get("publicKey").asString(), "boom").andExpect(status().isAccepted());
	}

	@Test
	void passwordGuessingIsLimitedPerAddress() throws Exception {
		login("198.51.100.1").andExpect(status().isUnauthorized());
		login("198.51.100.1").andExpect(status().isUnauthorized());
		login("198.51.100.1").andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));

		login("198.51.100.2").andExpect(status().isUnauthorized());
	}

	private ResultActions login(String address) throws Exception {
		return mvc.perform(post("/api/auth/login").with(from(address))
				.param("email", "ann@example.com").param("password", "a wrong guess"));
	}

	@Test
	void signUpsAreLimitedPerAddress() throws Exception {
		signup("198.51.100.3").andExpect(status().isCreated());
		signup("198.51.100.3").andExpect(status().isCreated());
		signup("198.51.100.3").andExpect(status().isTooManyRequests());

		signup("198.51.100.4").andExpect(status().isCreated());
	}

	private ResultActions signup(String address) throws Exception {
		return mvc.perform(post("/api/auth/signup").with(from(address))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"" + UUID.randomUUID() + "@example.com\", \"password\": \"long enough\"}"));
	}

	@Test
	void hugeBodiesAreRefused() throws Exception {
		JsonNode project = newProject();
		String key = project.get("publicKey").asString();

		send(project, key, "x".repeat(300_000)).andExpect(status().isContentTooLarge());
		mvc.perform(post("/api/ingest/{id}/events", project.get("id").asLong())
				.header("X-Argus-Key", key).header("Transfer-Encoding", "chunked")
				.contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isLengthRequired());
	}
}
