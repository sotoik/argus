import { afterEach, describe, expect, it } from "vitest";
import { addBreadcrumb, captureException, close, init, parseDsn, type EventPayload } from "../src/index";

interface Sent {
  endpoint: string;
  publicKey: string;
  event: EventPayload;
}

/** init() with a transport that records events instead of sending them. */
function initRecording(extra: { maxBreadcrumbs?: number } = {}): Sent[] {
  const sent: Sent[] = [];
  init({
    dsn: "http://abc123@localhost:8080/7",
    release: "1.2.3",
    tags: { plan: "free" },
    transport: async (endpoint, publicKey, event) => {
      sent.push({ endpoint, publicKey, event });
    },
    ...extra,
  });
  return sent;
}

afterEach(close);

describe("parseDsn", () => {
  it("splits a DSN into key and endpoint", () => {
    expect(parseDsn("https://abc123@errors.example.com/42")).toEqual({
      publicKey: "abc123",
      endpoint: "https://errors.example.com/api/ingest/42/events",
    });
  });

  it("rejects a DSN without key or project id", () => {
    expect(() => parseDsn("http://localhost:8080/1")).toThrow(/invalid DSN/);
    expect(() => parseDsn("http://abc@localhost:8080/")).toThrow(/invalid DSN/);
    expect(() => parseDsn("not a url")).toThrow(/invalid DSN/);
  });
});

describe("captureException", () => {
  it("sends the error with release, tags and stack frames", () => {
    const sent = initRecording();

    captureException(new TypeError("x is undefined"));

    expect(sent).toHaveLength(1);
    const { endpoint, publicKey, event } = sent[0]!;
    expect(endpoint).toBe("http://localhost:8080/api/ingest/7/events");
    expect(publicKey).toBe("abc123");
    expect(event.level).toBe("error");
    expect(event.release).toBe("1.2.3");
    expect(event.tags).toEqual({ plan: "free" });
    expect(event.exception.type).toBe("TypeError");
    expect(event.exception.message).toBe("x is undefined");
    expect(event.exception.frames.length).toBeGreaterThan(0);
  });

  it("handles thrown values that are not Error objects", () => {
    const sent = initRecording();

    captureException("plain string");
    captureException({ code: 42 });

    expect(sent.map((s) => s.event.exception)).toEqual([
      { type: "NonError", message: "plain string", frames: [] },
      { type: "NonError", message: '{"code":42}', frames: [] },
    ]);
  });

  it("attaches breadcrumbs and keeps only the newest ones", () => {
    const sent = initRecording({ maxBreadcrumbs: 2 });

    addBreadcrumb("ui.click", "first");
    addBreadcrumb("ui.click", "second");
    addBreadcrumb("http", "third");
    captureException(new Error("boom"));

    expect(sent[0]!.event.breadcrumbs.map((b) => b.message)).toEqual(["second", "third"]);
  });

  it("does nothing before init and never throws when the transport fails", () => {
    expect(() => captureException(new Error("ignored"))).not.toThrow();

    init({
      dsn: "http://abc123@localhost:8080/7",
      transport: () => {
        throw new Error("network down");
      },
    });
    expect(() => captureException(new Error("boom"))).not.toThrow();
  });
});
