package dev.argus.server.account;

import dev.argus.server.demo.DemoData;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;

/** Sign-up, the demo login and "who am I". Login and logout are handled by Spring Security (see SecurityConfig). */
@RestController
@RequestMapping("/api/auth")
public class AccountController {

	/** BCrypt cannot use more than this many bytes of a password. */
	private static final int MAX_PASSWORD_BYTES = 72;

	/** Short, because sessions live in memory and anyone can start one. */
	private static final int DEMO_SESSION_SECONDS = 30 * 60;

	private final AccountStore accounts;
	private final PasswordEncoder passwords;

	private final boolean signupEnabled;
	private final boolean demoEnabled;
	private final SecurityContextRepository sessions = new HttpSessionSecurityContextRepository();

	public AccountController(AccountStore accounts, PasswordEncoder passwords,
			@Value("${argus.signup.enabled:true}") boolean signupEnabled,
			@Value("${argus.demo.enabled:false}") boolean demoEnabled) {
		this.accounts = accounts;
		this.passwords = passwords;
		this.signupEnabled = signupEnabled;
		this.demoEnabled = demoEnabled;
	}

	public record SignupRequest(
			@NotBlank @Email @Size(max = 254) String email,
			@NotNull @Size(min = 10, max = MAX_PASSWORD_BYTES) String password) {
	}

	public record AccountView(long id, String email, boolean readOnly) {
	}

	public record Options(boolean signup, boolean demo) {
	}

	/** Tells the login page what to offer. */
	@GetMapping("/options")
	public Options options() {
		return new Options(signupEnabled, demoEnabled);
	}

	@PostMapping("/signup")
	@ResponseStatus(HttpStatus.CREATED)
	public AccountView signup(@Valid @RequestBody SignupRequest request) {
		if (!signupEnabled) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Sign-up is closed");
		}
		if (request.password().getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password is too long");
		}
		return accounts.create(request.email(), passwords.encode(request.password()))
				.map(AccountController::view)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered"));
	}

	/** Signs the visitor in to the shared read-only account, without a password. */
	@PostMapping("/demo")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void demo(HttpServletRequest request, HttpServletResponse response) {
		if (!demoEnabled) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
		// Never continue a session that existed before signing in.
		HttpSession old = request.getSession(false);
		if (old != null) {
			old.invalidate();
		}
		Account account = accounts.loadUserByUsername(DemoData.EMAIL);
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(
				UsernamePasswordAuthenticationToken.authenticated(account, null, account.getAuthorities()));
		request.getSession(true).setMaxInactiveInterval(DEMO_SESSION_SECONDS);
		sessions.saveContext(context, request, response);
	}

	@GetMapping("/me")
	public AccountView me(@AuthenticationPrincipal Account account) {
		return view(account);
	}

	private static AccountView view(Account account) {
		return new AccountView(account.id(), account.email(), account.readOnly());
	}
}
