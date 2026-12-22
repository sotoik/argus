package dev.argus.server;

import dev.argus.server.account.Account;
import dev.argus.server.account.AccountStore;
import jakarta.servlet.http.Cookie;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * For tests that are not about logging in: every request comes from a fresh account.
 * The CSRF cookie and header only have to match. Spring's csrf() helper is avoided because
 * it replaces the cookie handling for every test that shares the application context.
 */
final class TestAccounts {

	private TestAccounts() {
	}

	static MockMvc signedInMvc(WebApplicationContext context, AccountStore accounts) {
		Account account = accounts.create(UUID.randomUUID() + "@example.com", "unused").orElseThrow();
		return MockMvcBuilders.webAppContextSetup(context)
				.apply(springSecurity())
				.defaultRequest(get("/").with(user(account))
						.cookie(new Cookie("XSRF-TOKEN", "test")).header("X-XSRF-TOKEN", "test"))
				.build();
	}
}
