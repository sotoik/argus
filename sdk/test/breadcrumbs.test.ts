// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { addBreadcrumb, captureException, close, init, type EventPayload, type InitOptions } from "../src/index";
import { hidesErrors } from "../src/breadcrumbs";

const DSN = "https://abc123@errors.example/7";

let events: EventPayload[] = [];

function start(options: Partial<InitOptions> = {}): void {
  events = [];
  init({
    dsn: DSN,
    transport: async (_endpoint, _key, event) => {
      events.push(event);
    },
    ...options,
  });
}

/** The recorded steps as "category: message". */
function steps(): string[] {
  captureException(new Error(`check ${Math.random()}`));
  return events[events.length - 1]!.breadcrumbs.map((b) => `${b.category}: ${b.message}`);
}

function click(html: string, selector = "[data-target]"): void {
  document.body.innerHTML = html;
  document.querySelector(selector)!.dispatchEvent(new MouseEvent("click", { bubbles: true, composed: true }));
}

const nativeFetch = vi.fn<typeof fetch>();

beforeEach(() => {
  nativeFetch.mockReset().mockImplementation(async () => new Response("secret body", { status: 200 }));
  vi.stubGlobal("fetch", nativeFetch);
  vi.spyOn(console, "error").mockImplementation(() => {});
  vi.spyOn(console, "warn").mockImplementation(() => {});
  window.history.replaceState(null, "", "/start");
});

afterEach(() => {
  close();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe("clicks", () => {
  it("names buttons and links by their label, also when something inside them is clicked", () => {
    start();
    click(`<button>\n  Pay <b data-target>now</b>\n</button>`);
    click(`<a href="/cart" data-target>Cart</a>`);
    click(`<button aria-label="Close dialog" data-target>×</button>`);
    click(`<div id="menu" data-target>Some text</div>`);

    expect(steps()).toEqual([
      'ui.click: button "Pay now"',
      'ui.click: link "Cart"',
      'ui.click: button "Close dialog"',
      "ui.click: div#menu",
    ]);
  });

  it("never records what was typed", () => {
    start();
    click(`<input name="email" value="ann@example.com" data-target>`);
    click(`<textarea name="note" data-target>private note</textarea>`);
    click(`<div contenteditable="true">dear diary <a href="#" data-target>private link</a></div>`);

    expect(steps()).toEqual(["ui.click: input[name=email]", "ui.click: textarea[name=note]", "ui.click: link"]);
  });

  it("is recorded before the page's own handler runs, even if that stops the event", () => {
    start();
    document.body.innerHTML = "<button>Break</button>";
    const button = document.querySelector("button")!;
    let seen: string[] = [];
    button.addEventListener("click", (event) => {
      event.stopImmediatePropagation();
      seen = steps();
    });
    button.click();

    expect(seen).toEqual(['ui.click: button "Break"']);
  });
});

describe("requests", () => {
  it("records method, path and status, without the query string", async () => {
    start();
    nativeFetch.mockResolvedValueOnce(new Response(null, { status: 504 }));

    await fetch("/api/payments?token=secret#part", { method: "post", body: "card=secret" });
    await fetch(new Request("https://user.example/me?key=secret", { method: "PUT" }));
    await fetch(new URL("https://api.example/items"));
    await fetch("data:text/plain,secret");

    expect(steps()).toEqual([
      "http: POST /api/payments 504",
      "http: PUT https://user.example/me 200",
      "http: GET https://api.example/items 200",
      "http: GET data:… 200",
    ]);
  });

  it("hands the page exactly what fetch returned or threw", async () => {
    start();
    const response = new Response("ok");
    nativeFetch.mockResolvedValueOnce(response);
    const init = { method: "POST", body: "data" };
    expect(await fetch("/a", init)).toBe(response);
    expect(nativeFetch).toHaveBeenCalledWith("/a", init);

    const failure = new TypeError("Failed to fetch");
    nativeFetch.mockRejectedValueOnce(failure);
    await expect(fetch("/b")).rejects.toBe(failure);

    expect(steps()).toEqual(["http: POST /a 200", "http: GET /b failed"]);
  });

  it("knows when the browser hides errors of the SDK's own script", () => {
    const page = "https://shop.example";
    const cdn = "https://cdn.example/argus.js";
    expect(hidesErrors({ src: cdn, crossOrigin: null }, page)).toBe(true);
    expect(hidesErrors({ src: cdn, crossOrigin: "anonymous" }, page)).toBe(false);
    expect(hidesErrors({ src: `${page}/argus.js`, crossOrigin: null }, page)).toBe(false);
    expect(hidesErrors({ src: "", crossOrigin: null }, page)).toBe(false); // inline
    expect(hidesErrors(null, page)).toBe(false); // a module
  });

  it("does not record its own events", async () => {
    start({ transport: undefined });
    captureException(new Error("first"));
    await Promise.resolve();
    await fetch("https://errors.example/api/ingest/7/events", { method: "POST" });
    captureException(new Error("second"));

    const sent = nativeFetch.mock.calls.map((call) => JSON.parse(String(call[1]?.body ?? "{}")) as EventPayload);
    expect(sent[sent.length - 1]!.breadcrumbs).toEqual([]);
  });

  it("records XMLHttpRequest before the page's own handlers", () => {
    class FakeXhr extends EventTarget {
      readyState = 0;
      status = 0;
      opened: unknown[] = [];
      open(...args: unknown[]) {
        this.opened = args;
      }
      finish(status: number) {
        this.readyState = 4;
        this.status = status;
        this.dispatchEvent(new Event("readystatechange"));
      }
    }
    vi.stubGlobal("XMLHttpRequest", FakeXhr);
    start();

    const xhr = new FakeXhr();
    xhr.open("get", "/api/cart?user=secret", true);
    let seen: string[] = [];
    xhr.addEventListener("readystatechange", () => (seen = steps()));
    xhr.finish(500);
    expect(seen).toEqual(["http: GET /api/cart 500"]);
    expect(xhr.opened).toEqual(["get", "/api/cart?user=secret", true]);

    // The same object used again: one more step, not two.
    xhr.open("POST", "/api/cart");
    xhr.finish(0);
    expect(seen).toEqual(["http: GET /api/cart 500", "http: POST /api/cart failed"]);
  });
});

describe("navigation", () => {
  it("records page changes, not changes of the query string or an anchor", () => {
    start();
    window.history.pushState(null, "", "/cart?coupon=secret");
    window.history.replaceState(null, "", "/cart?coupon=other");
    window.history.pushState(null, "", "/cart#access_token=secret");
    window.history.pushState(null, "", "/app#/orders?id=secret");

    expect(steps()).toEqual(["navigation: /start -> /cart", "navigation: /cart -> /app#/orders"]);
  });
});

describe("console", () => {
  it("records errors and warnings and still prints them", () => {
    const printed = vi.mocked(console.error);
    start();
    const user = { email: "ann@example.com" };
    console.error("Payment failed", new TypeError("no total"), 42, user);
    console.warn("slow");

    expect(steps()).toEqual([
      "console.error: Payment failed TypeError: no total 42 [object Object]",
      "console.warn: slow",
    ]);
    expect(printed).toHaveBeenCalledWith("Payment failed", expect.any(TypeError), 42, user);
  });

  it("survives values that cannot be turned into text", () => {
    start();
    const hostile = Object.create(null) as object;
    expect(() => console.error(hostile, Symbol("s"))).not.toThrow();
    expect(steps()).toHaveLength(1);
  });
});

describe("switching off", () => {
  it("records nothing with autoBreadcrumbs: false, but keeps manual ones", async () => {
    start({ autoBreadcrumbs: false });
    click(`<button data-target>Pay</button>`);
    await fetch("/api");
    console.error("x");
    addBreadcrumb("cart", "coupon applied");

    expect(steps()).toEqual(["cart: coupon applied"]);
  });

  it("can switch off a single kind", () => {
    start({ autoBreadcrumbs: { console: false } });
    console.error("x");
    click(`<button data-target>Pay</button>`);

    expect(steps()).toEqual(['ui.click: button "Pay"']);
  });

  it("puts everything back on close", () => {
    const before = [window.fetch, console.error, console.warn, window.history.pushState, XMLHttpRequest.prototype.open];
    start();
    expect(window.fetch).not.toBe(before[0]);
    close();

    expect([
      window.fetch,
      console.error,
      console.warn,
      window.history.pushState,
      XMLHttpRequest.prototype.open,
    ]).toEqual(before);
  });

  it("goes silent, and leaves the page's wrapper alone, when fetch was wrapped again", async () => {
    start();
    const ours = window.fetch;
    const pages: typeof fetch = (...args) => ours(...args);
    window.fetch = pages;
    start(); // closes the first client

    await fetch("/api");
    expect(steps()).toEqual(["http: GET /api 200"]);
    close();
    expect(window.fetch).toBe(pages);
  });
});

describe("limits of the server", () => {
  it("cuts long texts instead of losing the event", () => {
    start({ maxBreadcrumbs: 5000 });
    for (let i = 0; i < 150; i++) {
      addBreadcrumb("x", "y".repeat(10_000));
    }
    captureException(new Error("z".repeat(10_000)));

    expect(events[0]!.breadcrumbs).toHaveLength(100);
    expect(events[0]!.breadcrumbs[0]!.message).toHaveLength(300);
    expect(events[0]!.exception.message).toHaveLength(4000);
  });
});
