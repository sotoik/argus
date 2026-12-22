package dev.argus.server.limit;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterTest {

	private final AtomicLong now = new AtomicLong();
	private final RateLimiter<String> limiter = new RateLimiter<>(2, Duration.ofSeconds(60), now::get);

	private void advance(Duration time) {
		now.addAndGet(time.toNanos());
	}

	@Test
	void refusesCallsAboveTheLimitUntilTheWindowEnds() {
		assertThat(limiter.tryAcquire("a")).isZero();
		assertThat(limiter.tryAcquire("a")).isZero();
		assertThat(limiter.tryAcquire("a")).isEqualTo(60);

		advance(Duration.ofMillis(59_500));
		assertThat(limiter.tryAcquire("a")).isEqualTo(1);

		advance(Duration.ofMillis(500));
		assertThat(limiter.tryAcquire("a")).isZero();
	}

	@Test
	void keysDoNotAffectEachOther() {
		limiter.tryAcquire("a");
		limiter.tryAcquire("a");

		assertThat(limiter.tryAcquire("a")).isPositive();
		assertThat(limiter.tryAcquire("b")).isZero();
	}

	@Test
	void simultaneousCallsCannotSlipPastTheLimit() {
		RateLimiter<String> busy = new RateLimiter<>(100, Duration.ofSeconds(60), now::get);

		long allowed = IntStream.range(0, 10_000).parallel().filter(i -> busy.tryAcquire("a") == 0).count();

		assertThat(allowed).isEqualTo(100);
	}

	@Test
	void forgetsKeysThatDoNotComeBack() {
		IntStream.range(0, 1000).forEach(i -> limiter.tryAcquire("visitor " + i));
		advance(Duration.ofSeconds(60));
		limiter.tryAcquire("someone else");

		assertThat(limiter.size()).isEqualTo(1);
	}

	@Test
	void ipv6AddressesOfOneNetworkCountAsOne() {
		assertThat(AuthRateLimitFilter.network("2001:db8:1:2::1"))
				.isEqualTo(AuthRateLimitFilter.network("2001:db8:1:2:ffff::9"))
				.isNotEqualTo(AuthRateLimitFilter.network("2001:db8:1:3::1"));
		assertThat(AuthRateLimitFilter.network("203.0.113.7")).isEqualTo("203.0.113.7");
	}
}
