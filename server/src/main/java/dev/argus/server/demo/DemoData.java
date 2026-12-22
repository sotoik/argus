package dev.argus.server.demo;

import dev.argus.server.event.EventPayload;
import dev.argus.server.event.EventPayload.Breadcrumb;
import dev.argus.server.event.EventPayload.ExceptionInfo;
import dev.argus.server.event.EventPayload.Frame;
import dev.argus.server.event.EventPayload.RequestInfo;
import dev.argus.server.ingest.IngestService;
import dev.argus.server.sourcemap.SourceMapStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The public demo: one read-only account with one project full of sample errors.
 *
 * Visitors can send their own errors to the project, so it is put back to the
 * samples every half hour. The project itself stays, so its DSN keeps working.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty("argus.demo.enabled")
public class DemoData {

	/** .invalid can never be a real address. */
	public static final String EMAIL = "demo@argus.invalid";

	private static final String FILE = "https://shop.example/assets/";

	/** A real build of a tiny shop. The first sample is what the browser reports when it crashes. */
	private static final String BUILT_FILE = "main-CkWirJtb.js";
	private static final String BUILT_RELEASE = "2.4.0";

	private final JdbcClient jdbc;
	private final SourceMapStore sourceMaps;
	private final IngestService ingest;
	private final TransactionTemplate transaction;

	public DemoData(JdbcClient jdbc, SourceMapStore sourceMaps, IngestService ingest, TransactionTemplate transaction) {
		this.jdbc = jdbc;
		this.sourceMaps = sourceMaps;
		this.ingest = ingest;
		this.transaction = transaction;
	}

	@EventListener(ApplicationReadyEvent.class)
	@Scheduled(initialDelayString = "PT30M", fixedDelayString = "PT30M")
	public void reset() {
		// All or nothing, so a visitor never sees a half-filled project.
		transaction.executeWithoutResult(status -> {
			long projectId = projectOf(demoAccount());
			jdbc.sql("DELETE FROM issues WHERE project_id = :id").param("id", projectId).update();
			sourceMaps.save(projectId, BUILT_RELEASE, "/assets/" + BUILT_FILE, sourceMap()); // before the errors
			SAMPLES.forEach(sample -> store(projectId, sample));
		});
	}

	private static byte[] sourceMap() {
		try {
			return new ClassPathResource("demo/" + BUILT_FILE + ".map").getContentAsByteArray();
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private long demoAccount() {
		// "!" is not a BCrypt hash, so no password matches it. The demo button is the only way in.
		jdbc.sql("""
				INSERT INTO users (email, password_hash, read_only) VALUES (:email, '!', true)
				ON CONFLICT (email) DO NOTHING
				""").param("email", EMAIL).update();
		return jdbc.sql("SELECT id FROM users WHERE email = :email AND read_only")
				.param("email", EMAIL).query(Long.class).optional()
				.orElseThrow(() -> new IllegalStateException(EMAIL + " is taken by a normal account"));
	}

	private long projectOf(long ownerId) {
		return jdbc.sql("SELECT id FROM projects WHERE owner_id = :id ORDER BY id LIMIT 1")
				.param("id", ownerId).query(Long.class).optional()
				.orElseGet(() -> {
					byte[] key = new byte[16];
					new SecureRandom().nextBytes(key);
					return jdbc.sql("""
							INSERT INTO projects (name, public_key, owner_id) VALUES ('demo-shop', :key, :id)
							RETURNING id
							""")
							.param("key", HexFormat.of().formatHex(key)).param("id", ownerId)
							.query(Long.class).single();
				});
	}

	/** Goes through the normal ingest code, then moves the events back in time. */
	private void store(long projectId, Sample sample) {
		Instant newest = Instant.now().minus(sample.newest());
		for (int i = sample.count() - 1; i >= 0; i--) {
			Instant at = newest.minus(sample.every().multipliedBy(i));
			UUID event = ingest.ingest(projectId, sample.payload(at));
			jdbc.sql("UPDATE events SET received_at = :at WHERE id = :id")
					.param("at", Timestamp.from(at)).param("id", event).update();
			if (i == 0) {
				jdbc.sql("""
						UPDATE issues SET status = :status,
						    first_seen = (SELECT min(received_at) FROM events WHERE issue_id = issues.id),
						    last_seen  = (SELECT max(received_at) FROM events WHERE issue_id = issues.id)
						WHERE id = (SELECT issue_id FROM events WHERE id = :event)
						""")
						.param("status", sample.status()).param("event", event).update();
			}
		}
	}

	/** One issue: {@code count} events, one {@code every} so often, the last one {@code newest} ago. */
	private record Sample(String status, String level, int count, Duration newest, Duration every, String release,
			String page, String type, String message, List<Frame> frames, List<String> steps) {

		EventPayload payload(Instant at) {
			// Steps are written as "category: message" and happened a few seconds apart.
			List<Breadcrumb> breadcrumbs = java.util.stream.IntStream.range(0, steps.size())
					.mapToObj(i -> {
						String[] step = steps.get(i).split(": ", 2);
						return new Breadcrumb(at.minusSeconds(4L * (steps.size() - i)).toString(), step[0], step[1]);
					})
					.toList();
			return new EventPayload(at.toString(), level, "browser", release, "production",
					new ExceptionInfo(type, message, frames), breadcrumbs, Map.of("plan", "free"),
					new RequestInfo("https://shop.example" + page,
							"Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/143.0 Safari/537.36"));
		}
	}

	private static Frame frame(String function, String file, int line, int column) {
		return new Frame(function, FILE + file, line, column);
	}

	private static final List<Sample> SAMPLES = List.of(
			new Sample("UNRESOLVED", "error", 24, Duration.ofMinutes(6), Duration.ofMinutes(47), BUILT_RELEASE, "/checkout",
					"TypeError", "Cannot read properties of undefined (reading 'total')",
					List.of(frame("a", BUILT_FILE, 1, 126), frame("c", BUILT_FILE, 1, 254),
							frame("HTMLInputElement.<anonymous>", BUILT_FILE, 1, 509)),
					List.of("navigation: /cart -> /checkout", "ui.click: button \"Change quantity\"", "http: GET /api/cart 200")),
			new Sample("UNRESOLVED", "error", 11, Duration.ofMinutes(38), Duration.ofHours(5), "2.4.0", "/checkout",
					"PaymentError", "Payment service timed out after 30000 ms",
					List.of(frame("requestPayment", "payment.js", 52, 11), frame("submitOrder", "checkout.js", 201, 7)),
					List.of("ui.click: button \"Pay now\"", "http: POST /api/payments 504",
							"console.error: Payment failed, giving up")),
			new Sample("UNRESOLVED", "warning", 7, Duration.ofHours(3), Duration.ofHours(9), "2.3.2", "/products/184",
					"SyntaxError", "Unexpected token '<', \"<!DOCTYPE \"... is not valid JSON",
					List.of(frame("loadReviews", "product.js", 88, 24)),
					List.of("navigation: / -> /products/184", "http: GET /api/reviews 502")),
			new Sample("UNRESOLVED", "error", 3, Duration.ofHours(20), Duration.ofDays(1), "2.3.2", "/account",
					"RangeError", "Invalid time value",
					List.of(frame("formatDate", "format.js", 14, 10), frame("OrderRow", "orders.js", 41, 18),
							frame("renderOrders", "orders.js", 73, 3)),
					List.of("navigation: /login -> /account", "ui.click: button \"Order history\"")),
			new Sample("RESOLVED", "error", 9, Duration.ofDays(4), Duration.ofHours(7), "2.3.1", "/search?q=lamp",
					"TypeError", "results.map is not a function",
					List.of(frame("renderResults", "search.js", 35, 20), frame("search", "search.js", 19, 5)),
					List.of("ui.click: button \"Search\"", "http: GET /api/search 200")),
			new Sample("IGNORED", "info", 15, Duration.ofHours(1), Duration.ofHours(11), "2.4.0", "/",
					"AbortError", "The user aborted a request.",
					List.of(frame("prefetch", "router.js", 9, 14)),
					List.of("navigation: / -> /sale")));
}
