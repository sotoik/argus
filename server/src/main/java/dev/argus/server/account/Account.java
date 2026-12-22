package dev.argus.server.account;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

/** The signed-in person. Controllers receive it through {@code @AuthenticationPrincipal}. */
public record Account(long id, String email, String passwordHash) implements UserDetails {

	@Override
	public String getUsername() {
		return email;
	}

	@Override
	public String getPassword() {
		return passwordHash;
	}

	/** There are no roles: what someone may see depends only on which projects they own. */
	@Override
	public Collection<? extends GrantedAuthority> getAuthorities() {
		return List.of();
	}

	/** Records print every field by default, which would put the hash in logs. */
	@Override
	public String toString() {
		return "Account[id=" + id + "]";
	}
}
