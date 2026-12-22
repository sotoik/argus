import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { captureException, close, init } from "../src/index";
import { MAX_EVENTS_PER_MINUTE, REPEAT_WINDOW_MS, Throttle } from "../src/throttle";

describe("Throttle", () => {
  it("lets the same error through once per window", () => {
    const throttle = new Throttle();

    expect(throttle.allow("a", 0)).toBe(true);
    expect(throttle.allow("a", REPEAT_WINDOW_MS - 1)).toBe(false);
    expect(throttle.allow("b", REPEAT_WINDOW_MS - 1)).toBe(true);
    // Counted from the last one sent, so an endless loop still reports regularly.
    expect(throttle.allow("a", REPEAT_WINDOW_MS)).toBe(true);
  });

  it("caps different errors per minute", () => {
    const throttle = new Throttle();
    const allowed = Array.from({ length: 100 }, (_, i) => throttle.allow(`error ${i}`, i)).filter(Boolean);

    expect(allowed).toHaveLength(MAX_EVENTS_PER_MINUTE);
    expect(throttle.allow("next minute", 60_000)).toBe(true);
  });

  it("sends nothing while paused", () => {
    const throttle = new Throttle();
    throttle.pause(10_000, 0);

    expect(throttle.allow("a", 9_999)).toBe(false);
    expect(throttle.allow("a", 10_000)).toBe(true);
  });
});

describe("the SDK under a flood", () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    close();
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  function stubFetch(response: () => Response) {
    const fetchMock = vi.fn(async () => response());
    vi.stubGlobal("fetch", fetchMock);
    init({ dsn: "http://abc123@localhost:8080/7" });
    return fetchMock;
  }

  it("sends one request for an error thrown in a loop", () => {
    const fetchMock = stubFetch(() => new Response(null, { status: 202 }));

    for (let i = 0; i < 1000; i++) {
      captureException(new Error("same place, same message"));
    }
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("stops for as long as the server says in Retry-After", async () => {
    const fetchMock = stubFetch(() => new Response(null, { status: 429, headers: { "Retry-After": "20" } }));

    captureException(new Error("first"));
    await vi.advanceTimersByTimeAsync(19_000);
    captureException(new Error("second"));
    expect(fetchMock).toHaveBeenCalledTimes(1);

    await vi.advanceTimersByTimeAsync(1_000);
    captureException(new Error("third"));
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it("waits a minute when Retry-After is missing or unreadable", async () => {
    const fetchMock = stubFetch(() => new Response(null, { status: 429 }));

    captureException(new Error("first"));
    await vi.advanceTimersByTimeAsync(59_000);
    captureException(new Error("second"));
    expect(fetchMock).toHaveBeenCalledTimes(1);

    await vi.advanceTimersByTimeAsync(1_000);
    captureException(new Error("third"));
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });
});
