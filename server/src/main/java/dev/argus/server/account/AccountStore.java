package dev.argus.server.account;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Optional;

/** Spring Security calls {@link #loadUserByUsername} during login and compares the password itself. */
@Repository
public class AccountStore implements UserDetailsService {

	private final JdbcClient jdbc;

	public AccountStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Empty when the email is taken. One statement, so two simultaneous sign-ups cannot both succeed. */
	@Transactional
	public Optional<Account> create(String email, String passwordHash) {
		Optional<Account> created = jdbc.sql("""
				INSERT INTO users (email, password_hash) VALUES (:email, :hash)
				ON CONFLICT (email) DO NOTHING
				RETURNING id, email, password_hash, read_only
				""")
				.param("email", normalize(email))
				.param("hash", passwordHash)
				.query(Account.class)
				.optional();
		created.ifPresent(account -> jdbc.sql("UPDATE projects SET owner_id = :id WHERE owner_id IS NULL")
				.param("id", account.id())
				.update());
		return created;
	}

	@Override
	public Account loadUserByUsername(String email) {
		return jdbc.sql("SELECT id, email, password_hash, read_only FROM users WHERE email = :email")
				.param("email", normalize(email))
				.query(Account.class)
				.optional()
				.orElseThrow(() -> new UsernameNotFoundException("No such account"));
	}

	private static String normalize(String email) {
		return email.trim().toLowerCase(Locale.ROOT);
	}
}
