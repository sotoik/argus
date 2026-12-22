package dev.faultline.server.ingest;

import dev.faultline.server.event.EventPayload.ExceptionInfo;
import dev.faultline.server.event.EventPayload.Frame;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FingerprinterTest {

	private static ExceptionInfo error(String type, String message, Frame... frames) {
		return new ExceptionInfo(type, message, List.of(frames));
	}

	@Test
	void sameStackGroupsTogetherEvenWhenMessageAndLineNumbersDiffer() {
		String first = Fingerprinter.fingerprint(error("TypeError", "x is undefined",
				new Frame("render", "https://app.example/assets/app.js", 10, 5)));
		String second = Fingerprinter.fingerprint(error("TypeError", "y is undefined",
				new Frame("render", "https://app.example/assets/app.js", 42, 9)));

		assertThat(first).isEqualTo(second);
	}

	@Test
	void sameFileOnAnotherHostOrWithCacheBusterGroupsTogether() {
		String production = Fingerprinter.fingerprint(error("TypeError", "boom",
				new Frame("render", "https://app.example/assets/app.js?v=3", 1, 1)));
		String staging = Fingerprinter.fingerprint(error("TypeError", "boom",
				new Frame("render", "http://localhost:5173/assets/app.js", 1, 1)));

		assertThat(production).isEqualTo(staging);
	}

	@Test
	void differentTypeOrFunctionSplitsIntoSeparateIssues() {
		Frame frame = new Frame("render", "/assets/app.js", 1, 1);
		String base = Fingerprinter.fingerprint(error("TypeError", "boom", frame));

		assertThat(Fingerprinter.fingerprint(error("RangeError", "boom", frame))).isNotEqualTo(base);
		assertThat(Fingerprinter.fingerprint(error("TypeError", "boom", new Frame("save", "/assets/app.js", 1, 1))))
				.isNotEqualTo(base);
	}

	@Test
	void framesBelowTheLimitDoNotAffectGrouping() {
		Frame[] shared = new Frame[Fingerprinter.MAX_FRAMES];
		for (int i = 0; i < shared.length; i++) {
			shared[i] = new Frame("fn" + i, "/app.js", i, 1);
		}
		Frame[] withExtra = java.util.Arrays.copyOf(shared, shared.length + 1);
		withExtra[shared.length] = new Frame("differentCaller", "/other.js", 1, 1);

		assertThat(Fingerprinter.fingerprint(error("Error", "boom", withExtra)))
				.isEqualTo(Fingerprinter.fingerprint(error("Error", "boom", shared)));
	}

	@Test
	void withoutStackTheMessageIsUsedWithNumbersMasked() {
		String first = Fingerprinter.fingerprint(new ExceptionInfo("Error", "User 41 not found", List.of()));
		String second = Fingerprinter.fingerprint(new ExceptionInfo("Error", "User 97 not found", null));
		String other = Fingerprinter.fingerprint(new ExceptionInfo("Error", "Order 41 not found", null));

		assertThat(first).isEqualTo(second).isNotEqualTo(other);
	}
}
