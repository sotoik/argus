package dev.argus.server.config;

import dev.argus.server.account.Account;
import dev.argus.server.limit.AuthRateLimitFilter;
import dev.argus.server.limit.LimitProperties;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;

@Configuration
public class SecurityConfig {

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	/**
	 * Called by the SDK from other websites, and by the builds that upload source maps.
	 * There is no login, cookie or CSRF token; the controllers check the project's keys.
	 * Only ingest is open to browsers on other origins (see CorsConfig).
	 */
	@Bean
	@Order(1)
	SecurityFilterChain projectKeys(HttpSecurity http) throws Exception {
		return http
				.securityMatcher("/api/ingest/**", "/api/sourcemaps/**")
				.cors(Customizer.withDefaults()) // the rules in CorsConfig
				.csrf(AbstractHttpConfigurer::disable)
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
				.build();
	}

	/** Everything else is the dashboard. Its API needs a session unless listed here; its pages hold no data. */
	@Bean
	@Order(2)
	SecurityFilterChain dashboard(HttpSecurity http, LimitProperties limits) throws Exception {
		return http
				.authorizeHttpRequests(requests -> requests
						// Without this, a 404 or 400 would turn into a 401 on its way to the error page.
						.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
						.requestMatchers("/actuator/health/**").permitAll()
						.requestMatchers(HttpMethod.POST, "/api/auth/signup", "/api/auth/demo").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/auth/options").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/**").authenticated()
						.requestMatchers("/api/**").hasAuthority(Account.WRITE)
						.requestMatchers("/actuator/**").authenticated()
						.requestMatchers(HttpMethod.GET, "/**").permitAll()
						.anyRequest().denyAll())
				// The token travels in the XSRF-TOKEN cookie; the dashboard echoes it in a header.
				.csrf(csrf -> csrf.spa())
				.formLogin(login -> login
						.loginProcessingUrl("/api/auth/login")
						.usernameParameter("email")
						.successHandler((request, response, auth) -> response.setStatus(HttpStatus.NO_CONTENT.value()))
						.failureHandler((request, response, e) -> response.setStatus(HttpStatus.UNAUTHORIZED.value())))
				.logout(logout -> logout
						.logoutUrl("/api/auth/logout")
						.logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
				// An API answers 401 instead of redirecting to a login page.
				.exceptionHandling(errors -> errors
						.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
				// Before the password check, because hashing a password is slow on purpose.
				.addFilterBefore(new AuthRateLimitFilter(limits), UsernamePasswordAuthenticationFilter.class)
				.requestCache(cache -> cache.disable())
				.build();
	}
}
