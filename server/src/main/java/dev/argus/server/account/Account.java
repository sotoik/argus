package dev.argus.server.account;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

/** The signed-in person. Controllers receive it through {@code @AuthenticationPrincipal}. */
public record Account(long id, String email, String passwordHash, boolean readOnly) implements UserDetails {

	public static final String WRITE = "WRITE";

	@Override
	public String getUsername() {
		return email;
	}

	@Override
	public String getPassword() {
		return passwordHash;
	}

	/** What someone may see depends on the projects they own. The only right is to change things. */
	@Override
	public Collection<? extends GrantedAuthority> getAuthorities() {
		return readOnly ? List.of() : List.of(new SimpleGrantedAuthority(WRITE));
	}

	/** Records print every field by default, which would put the hash in logs. */
	@Override
	public String toString() {
		return "Account[id=" + id + "]";
	}
}
