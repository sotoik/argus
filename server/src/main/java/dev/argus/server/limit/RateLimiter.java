package dev.argus.server.limit;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Allows {@code limit} calls per key in each window. A key's window starts with its
 * first call. Counts are kept in memory, so each server instance has its own.
 */
public final class RateLimiter<K> {

	private record Window(long start, int count) {
	}

	private final int limit;
	private final long windowNanos;
	private final LongSupplier clock;
	private final ConcurrentHashMap<K, Window> windows = new ConcurrentHashMap<>();
	private final AtomicLong lastCleanup;

	public RateLimiter(int limit, Duration window) {
		this(limit, window, System::nanoTime);
	}

	RateLimiter(int limit, Duration window, LongSupplier clock) {
		this.limit = limit;
		this.windowNanos = window.toNanos();
		this.clock = clock;
		this.lastCleanup = new AtomicLong(clock.getAsLong());
	}

	/** Returns 0 when the call is allowed, otherwise the seconds to wait before trying again. */
	public long tryAcquire(K key) {
		long now = clock.getAsLong();
		removeExpired(now);
		// compute() is atomic per key, so simultaneous calls cannot slip past the limit.
		Window window = windows.compute(key, (k, current) -> {
			if (current == null || expired(current, now)) {
				return new Window(now, 1);
			}
			// Stops counting one above the limit, so the number cannot overflow.
			return current.count() > limit ? current : new Window(current.start(), current.count() + 1);
		});
		if (window.count() <= limit) {
			return 0;
		}
		long remaining = windowNanos - (now - window.start());
		return Math.max(1, Math.ceilDiv(remaining, 1_000_000_000L));
	}

	/** Once per window, so keys that never come back do not pile up. */
	private void removeExpired(long now) {
		long last = lastCleanup.get();
		if (now - last >= windowNanos && lastCleanup.compareAndSet(last, now)) {
			windows.values().removeIf(window -> expired(window, now));
		}
	}

	private boolean expired(Window window, long now) {
		return now - window.start() >= windowNanos;
	}

	int size() {
		return windows.size();
	}
}
