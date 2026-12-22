package dev.argus.server.limit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Slows down password guessing and mass sign-ups. Limits go by address and not by
 * email, because a limit per email would let anyone lock someone else out.
 *
 * Not a Spring bean on purpose: Spring Boot would register it a second time, outside
 * the security chain, and every attempt would count twice.
 */
public final class AuthRateLimitFilter extends OncePerRequestFilter {

	private final RateLimiter<String> logins;
	private final RateLimiter<String> signups;

	public AuthRateLimitFilter(LimitProperties limits) {
		this.logins = new RateLimiter<>(limits.loginsPer15Minutes(), Duration.ofMinutes(15));
		this.signups = new RateLimiter<>(limits.signupsPerHour(), Duration.ofHours(1));
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		RateLimiter<String> limiter = limiterFor(request);
		long retryAfter = limiter == null ? 0 : limiter.tryAcquire(network(request.getRemoteAddr()));
		if (retryAfter > 0) {
			response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
			response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
			return;
		}
		chain.doFilter(request, response);
	}

	private RateLimiter<String> limiterFor(HttpServletRequest request) {
		if (!"POST".equals(request.getMethod())) {
			return null;
		}
		return switch (request.getRequestURI().substring(request.getContextPath().length())) {
			case "/api/auth/login", "/api/auth/demo" -> logins;
			case "/api/auth/signup" -> signups;
			default -> null;
		};
	}

	/** One IPv6 customer usually gets a whole /64, so its addresses count as one. */
	static String network(String address) {
		if (!address.contains(":")) {
			return address;
		}
		try {
			// An address with a colon is never looked up as a host name.
			byte[] bytes = InetAddress.getByName(address).getAddress();
			return bytes.length == 16 ? HexFormat.of().formatHex(Arrays.copyOf(bytes, 8)) : address;
		}
		catch (UnknownHostException e) {
			return address;
		}
	}
}
