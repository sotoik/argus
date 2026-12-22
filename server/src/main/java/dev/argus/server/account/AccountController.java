package dev.argus.server.account;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;

/** Sign-up and "who am I". Login and logout are handled by Spring Security (see SecurityConfig). */
@RestController
@RequestMapping("/api/auth")
public class AccountController {

	/** BCrypt cannot use more than this many bytes of a password. */
	private static final int MAX_PASSWORD_BYTES = 72;

	private final AccountStore accounts;
	private final PasswordEncoder passwords;

	public AccountController(AccountStore accounts, PasswordEncoder passwords) {
		this.accounts = accounts;
		this.passwords = passwords;
	}

	public record SignupRequest(
			@NotBlank @Email @Size(max = 254) String email,
			@NotNull @Size(min = 10, max = MAX_PASSWORD_BYTES) String password) {
	}

	public record AccountView(long id, String email) {
	}

	@PostMapping("/signup")
	@ResponseStatus(HttpStatus.CREATED)
	public AccountView signup(@Valid @RequestBody SignupRequest request) {
		if (request.password().getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password is too long");
		}
		return accounts.create(request.email(), passwords.encode(request.password()))
				.map(AccountController::view)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered"));
	}

	@GetMapping("/me")
	public AccountView me(@AuthenticationPrincipal Account account) {
		return view(account);
	}

	private static AccountView view(Account account) {
		return new AccountView(account.id(), account.email());
	}
}
