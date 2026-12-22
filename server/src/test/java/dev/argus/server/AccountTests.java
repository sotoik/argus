package dev.argus.server;

import dev.argus.server.account.AccountStore;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Logging in the way a browser does, and keeping one person's data away from another. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class AccountTests {

	private static final String PASSWORD = "correct horse battery";
	private static final String ERROR = "{\"level\": \"error\", \"exception\": {\"type\": \"Error\", \"message\": \"boom\"}}";

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private AccountStore accounts;

	@Autowired
	private ObjectMapper json;

	@Autowired
	private JdbcClient jdbc;

	private MockMvc mvc;
	private String email;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
				// Its own address per test, so the tests do not use up each other's sign-up limit.
				.defaultRequest(get("/").with(RateLimitTests.from("test-" + UUID.randomUUID())))
				.build();
		email = UUID.randomUUID() + "@example.com";
	}

	/** The XSRF-TOKEN cookie the server hands out on any request, signed in or not. */
	private Cookie csrfCookie() throws Exception {
		Cookie cookie = mvc.perform(get("/api/auth/me")).andReturn().getResponse().getCookie("XSRF-TOKEN");
		assertThat(cookie).isNotNull();
		return cookie;
	}

	private ResultActions signup(String email, String password) throws Exception {
		Cookie csrf = csrfCookie();
		return mvc.perform(post("/api/auth/signup").cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue())
				.contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(java.util.Map.of("email", email, "password", password))));
	}

	private ResultActions login(String email, String password) throws Exception {
		Cookie csrf = csrfCookie();
		return mvc.perform(post("/api/auth/login").cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue())
				.param("email", email).param("password", password));
	}

	private MockHttpSession session(String email) throws Exception {
		return (MockHttpSession) login(email, PASSWORD).andExpect(status().isNoContent())
				.andReturn().getRequest().getSession(false);
	}

	@Test
	void signUpLogInAndLogOut() throws Exception {
		signup(email, PASSWORD).andExpect(status().isCreated()).andExpect(jsonPath("$.email").value(email));

		MockHttpSession session = session(email);
		mvc.perform(get("/api/auth/me").session(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(email))
				.andExpect(jsonPath("$.passwordHash").doesNotExist());

		Cookie csrf = csrfCookie();
		mvc.perform(post("/api/auth/logout").session(session).cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue()))
				.andExpect(status().isNoContent());
		assertThat(session.isInvalid()).isTrue();
	}

	@Test
	void wrongPasswordAndUnknownEmailLookTheSame() throws Exception {
		signup(email, PASSWORD).andExpect(status().isCreated());

		login(email, "not the password").andExpect(status().isUnauthorized());
		login("nobody-" + email, PASSWORD).andExpect(status().isUnauthorized());
	}

	@Test
	void emailIsUniqueIgnoringCase() throws Exception {
		signup(email, PASSWORD).andExpect(status().isCreated());

		signup(email.toUpperCase(), PASSWORD).andExpect(status().isConflict());
		login(email.toUpperCase(), PASSWORD).andExpect(status().isNoContent());
	}

	@Test
	void invalidSignUpsAreRejected() throws Exception {
		signup("not-an-email", PASSWORD).andExpect(status().isBadRequest());
		signup(email, "too short").andExpect(status().isBadRequest());
		signup(email, "é".repeat(40)).andExpect(status().isBadRequest()); // 40 characters but 80 bytes
	}

	@Test
	void passwordIsStoredHashed() throws Exception {
		signup(email, PASSWORD).andExpect(status().isCreated());

		assertThat(accounts.loadUserByUsername(email).passwordHash()).startsWith("$2").doesNotContain(PASSWORD);
	}

	@Test
	void dashboardApiNeedsALogin() throws Exception {
		mvc.perform(get("/api/projects")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/projects/1/issues")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/issues/1")).andExpect(status().isUnauthorized());
		mvc.perform(get("/actuator/health")).andExpect(status().isOk());
	}

	@Test
	void demoLoginIsOffUnlessEnabled() throws Exception {
		mvc.perform(get("/api/auth/options")).andExpect(jsonPath("$.demo").value(false));

		Cookie csrf = csrfCookie();
		mvc.perform(post("/api/auth/demo").cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue()))
				.andExpect(status().isNotFound());
	}

	@Test
	void changesWithoutTheCsrfTokenAreRejected() throws Exception {
		signup(email, PASSWORD).andExpect(status().isCreated());

		mvc.perform(post("/api/projects").session(session(email))
				.contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"x\"}"))
				.andExpect(status().isForbidden());
	}

	@Test
	void sdkNeedsNoLoginAndWorksFromOtherSites() throws Exception {
		signup(email, PASSWORD).andExpect(status().isCreated());
		JsonNode project = createProject(session(email));

		mvc.perform(options("/api/ingest/{id}/events", project.get("id").asLong())
				.header("Origin", "https://shop.example")
				.header("Access-Control-Request-Method", "POST")
				.header("Access-Control-Request-Headers", "content-type,x-argus-key"))
				.andExpect(status().isOk())
				.andExpect(header().string("Access-Control-Allow-Origin", "*"));
		ingest(project).andExpect(status().isAccepted())
				.andExpect(header().string("Access-Control-Allow-Origin", "*"));
	}

	@Test
	void nobodySeesOrChangesSomeoneElsesProject() throws Exception {
		signup(email, PASSWORD).andExpect(status().isCreated());
		MockHttpSession owner = session(email);
		JsonNode project = createProject(owner);
		long projectId = project.get("id").asLong();
		ingest(project).andExpect(status().isAccepted());
		long issueId = json.readTree(mvc.perform(get("/api/projects/{id}/issues", projectId).session(owner))
				.andReturn().getResponse().getContentAsString()).get("items").get(0).get("id").asLong();

		String otherEmail = "other-" + email;
		signup(otherEmail, PASSWORD).andExpect(status().isCreated());
		MockHttpSession other = session(otherEmail);
		Cookie csrf = csrfCookie();

		mvc.perform(get("/api/projects").session(other)).andExpect(jsonPath("$.length()").value(0));
		mvc.perform(get("/api/projects/{id}", projectId).session(other)).andExpect(status().isNotFound());
		mvc.perform(get("/api/projects/{id}/issues", projectId).session(other)).andExpect(status().isNotFound());
		mvc.perform(get("/api/issues/{id}", issueId).session(other)).andExpect(status().isNotFound());
		mvc.perform(get("/api/issues/{id}/events", issueId).session(other)).andExpect(status().isNotFound());
		mvc.perform(patch("/api/projects/{id}", projectId).session(other)
				.cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue())
				.contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"mine now\"}"))
				.andExpect(status().isNotFound());
		mvc.perform(patch("/api/issues/{id}", issueId).session(other)
				.cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue())
				.contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"RESOLVED\"}"))
				.andExpect(status().isNotFound());
		mvc.perform(delete("/api/projects/{id}", projectId).session(other)
				.cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue()))
				.andExpect(status().isNotFound());

		mvc.perform(get("/api/projects/{id}", projectId).session(owner))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value("shop"));
		mvc.perform(get("/api/issues/{id}", issueId).session(owner))
				.andExpect(jsonPath("$.status").value("UNRESOLVED"));
	}

	@Test
	void firstNewAccountTakesOverProjectsFromBeforeAccountsExisted() throws Exception {
		long id = jdbc.sql("INSERT INTO projects (name, public_key) VALUES ('old', :key) RETURNING id")
				.param("key", UUID.randomUUID().toString()).query(Long.class).single();

		signup(email, PASSWORD).andExpect(status().isCreated());
		signup("later-" + email, PASSWORD).andExpect(status().isCreated());

		mvc.perform(get("/api/projects/{id}", id).session(session(email))).andExpect(status().isOk());
		mvc.perform(get("/api/projects/{id}", id).session(session("later-" + email))).andExpect(status().isNotFound());
	}

	private JsonNode createProject(MockHttpSession session) throws Exception {
		Cookie csrf = csrfCookie();
		return json.readTree(mvc.perform(post("/api/projects").session(session)
				.cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue())
				.contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"shop\"}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.ownerId").doesNotExist())
				.andReturn().getResponse().getContentAsString());
	}

	private ResultActions ingest(JsonNode project) throws Exception {
		return mvc.perform(post("/api/ingest/{id}/events", project.get("id").asLong())
				.header("Origin", "https://shop.example")
				.header("X-Argus-Key", project.get("publicKey").asString())
				.contentType(MediaType.APPLICATION_JSON).content(ERROR));
	}
}
