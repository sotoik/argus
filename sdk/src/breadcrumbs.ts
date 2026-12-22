import type { AutoBreadcrumbs } from "./types";

// Records what happened before an error: clicks, requests, page changes and
// console output. This code runs inside somebody else's page, so two rules apply:
//
//   1. The page must not notice. Every wrapper passes arguments, results and
//      errors through unchanged, and a failure in here is swallowed.
//   2. Nothing private is recorded: no typed text, no request or response
//      bodies, and no query strings, which often carry tokens.

type RecordStep = (category: string, message: string) => void;
type Uninstall = () => void;

const MAX_LABEL_LENGTH = 60;

/**
 * Browsers hide errors that come from a script of another origin, such as a CDN, unless
 * its tag has the `crossorigin` attribute. A failed request belongs to the script that
 * called fetch, and with our wrapper in between that is this one.
 */
export function hidesErrors(script: { src?: string; crossOrigin?: string | null } | null, pageOrigin: string): boolean {
  return !!script?.src && script.crossOrigin == null && new URL(script.src, pageOrigin).origin !== pageOrigin;
}

// Only known while this file is being loaded. Null for modules, which never have the problem.
const errorsAreHidden =
  typeof document !== "undefined" &&
  hidesErrors(document.currentScript as HTMLScriptElement | null, window.location.origin);

/** Starts the recorders and returns a function that stops them. `ignoreUrl` is where our own events go. */
export function recordBreadcrumbs(enabled: AutoBreadcrumbs, ignoreUrl: string, add: RecordStep): Uninstall {
  let active = true;
  // Something else may have wrapped our wrapper by the time we stop. Then it
  // cannot be removed, but it can go silent.
  const record: RecordStep = (category, message) => {
    if (active) {
      add(category, message);
    }
  };

  const uninstalls: Uninstall[] = [];
  if (enabled.clicks !== false) uninstalls.push(recordClicks(record));
  if (enabled.requests !== false) {
    uninstalls.push(recordXhr(ignoreUrl, record));
    // Missing a breadcrumb is better than losing the error itself.
    if (!errorsAreHidden) uninstalls.push(recordFetch(ignoreUrl, record));
  }
  if (enabled.navigation !== false) uninstalls.push(recordNavigation(record));
  if (enabled.console !== false) uninstalls.push(recordConsole(record));

  return () => {
    active = false;
    uninstalls.forEach((uninstall) => uninstall());
  };
}

/** Swaps a method for a wrapped one. The returned function puts it back, unless somebody wrapped it again. */
function wrap<T extends object, K extends keyof T>(target: T, name: K, wrapper: (original: T[K]) => T[K]): Uninstall {
  const original = target[name];
  if (typeof original !== "function") {
    return () => {};
  }
  const wrapped = wrapper(original);
  target[name] = wrapped;
  return () => {
    if (target[name] === wrapped) {
      target[name] = original;
    }
  };
}

function quietly(work: () => void): void {
  try {
    work();
  } catch {
    // Losing a breadcrumb is fine. Breaking the page is not.
  }
}

// --- Clicks ---------------------------------------------------------------

function recordClicks(record: RecordStep): Uninstall {
  const onClick = (event: Event): void =>
    quietly(() => {
      // composedPath sees inside web components, where event.target only shows the outer element.
      const target = event.composedPath()[0] ?? event.target;
      if (target instanceof Element) {
        record("ui.click", describeElement(target));
      }
    });
  // Capture phase: runs before the page's own handler, which may be the one that throws.
  window.addEventListener("click", onClick, true);
  return () => window.removeEventListener("click", onClick, true);
}

/** `button "Pay now"`, `link "Cart"`, `input[name=email]`, `div#menu`. Never what somebody typed. */
export function describeElement(target: Element): string {
  const labelled = target.closest("button, a, summary, [role=button], [role=link], [role=tab], [role=menuitem]");
  if (labelled) {
    const kind = labelled.tagName === "A" ? "link" : (labelled.getAttribute("role") ?? labelled.tagName.toLowerCase());
    // Text inside an editor was typed by the visitor, even when it is a link.
    const editable = labelled.closest("[contenteditable]:not([contenteditable=false])");
    const text = editable ? "" : (labelled.getAttribute("aria-label") ?? labelled.textContent ?? "");
    const label = text.replace(/\s+/g, " ").trim();
    return label ? `${kind} "${shorten(label, MAX_LABEL_LENGTH)}"` : kind + identify(labelled);
  }
  return target.tagName.toLowerCase() + identify(target);
}

function identify(element: Element): string {
  const name = element.getAttribute("name");
  return element.id ? `#${element.id}` : name ? `[name=${name}]` : "";
}

export function shorten(text: string, max: number): string {
  return text.length > max ? `${text.slice(0, max - 1)}…` : text;
}

// --- Requests -------------------------------------------------------------

function recordFetch(ignoreUrl: string, record: RecordStep): Uninstall {
  return wrap(
    window,
    "fetch",
    (original) =>
      function (this: unknown, ...args: Parameters<typeof fetch>) {
        const done = (outcome: string | number): void =>
          quietly(() => {
            const [input, init] = args;
            const request = typeof input === "object" && "url" in input ? input : undefined;
            recordRequest(init?.method ?? request?.method ?? "GET", request?.url ?? String(input), outcome);
          });
        // The page has to get this new promise. If we listened on the side and returned
        // the original, a failed request nobody handles would count as handled, and its
        // "unhandledrejection" event, which we want to report, would never fire.
        return original.apply(this as typeof globalThis, args).then(
          (response) => {
            done(response.status);
            return response;
          },
          (error: unknown) => {
            done("failed");
            throw error;
          },
        );
      },
  );

  function recordRequest(method: string, url: string, outcome: string | number): void {
    if (!url.startsWith(ignoreUrl)) {
      record("http", `${method.toUpperCase()} ${describeUrl(url)} ${outcome}`);
    }
  }
}

function recordXhr(ignoreUrl: string, record: RecordStep): Uninstall {
  if (typeof XMLHttpRequest === "undefined") {
    return () => {};
  }
  const requests = new WeakMap<XMLHttpRequest, { method: string; url: string }>();

  return wrap(
    XMLHttpRequest.prototype,
    "open",
    (original) =>
      function (this: XMLHttpRequest, ...args: unknown[]) {
        quietly(() => {
          const isNew = !requests.has(this);
          requests.set(this, { method: String(args[0]), url: String(args[1]) });
          if (isNew) {
            // Added in open(), so it runs before the handlers the page adds later.
            this.addEventListener("readystatechange", () => quietly(() => finished(this)));
          }
        });
        return (original as (...args: unknown[]) => void).apply(this, args);
      } as XMLHttpRequest["open"],
  );

  function finished(xhr: XMLHttpRequest): void {
    const request = requests.get(xhr);
    if (xhr.readyState === 4 && request && !request.url.startsWith(ignoreUrl)) {
      // Status 0: no answer, blocked by CORS, or cancelled.
      record("http", `${request.method.toUpperCase()} ${describeUrl(request.url)} ${xhr.status || "failed"}`);
    }
  }
}

/** The path, plus the origin when it is another site. Without query string, fragment or credentials. */
export function describeUrl(url: string): string {
  const parsed = new URL(url, window.location.href);
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
    return `${parsed.protocol}…`; // a data: URL is its own content
  }
  return parsed.origin === window.location.origin ? parsed.pathname : parsed.origin + parsed.pathname;
}

// --- Page changes ---------------------------------------------------------

function recordNavigation(record: RecordStep): Uninstall {
  let current = currentPage();
  const check = (): void =>
    quietly(() => {
      const next = currentPage();
      if (next !== current) {
        record("navigation", `${current} -> ${next}`);
        current = next;
      }
    });
  const wrapHistory = (name: "pushState" | "replaceState"): Uninstall =>
    wrap(
      window.history,
      name,
      (original) =>
        function (this: History, ...args) {
          original.apply(this, args);
          check();
        },
    );

  const uninstalls = [wrapHistory("pushState"), wrapHistory("replaceState")];
  window.addEventListener("popstate", check, true);
  window.addEventListener("hashchange", check, true);
  return () => {
    uninstalls.forEach((uninstall) => uninstall());
    window.removeEventListener("popstate", check, true);
    window.removeEventListener("hashchange", check, true);
  };
}

function currentPage(): string {
  const { pathname, hash } = window.location;
  // "#/cart" is a page of a hash router. Any other fragment is an anchor, or a login token.
  return pathname + (hash.startsWith("#/") ? hash.replace(/\?.*$/, "") : "");
}

// --- Console --------------------------------------------------------------

function recordConsole(record: RecordStep): Uninstall {
  const uninstalls = (["error", "warn"] as const).map((level) =>
    wrap(
      console,
      level,
      (original) =>
        function (this: Console, ...args: unknown[]) {
          quietly(() => record(`console.${level}`, args.map(describeArgument).join(" ")));
          original.apply(this, args);
        },
    ),
  );
  return () => uninstalls.forEach((uninstall) => uninstall());
}

/** Objects are named, not printed: they can be huge and hold personal data. */
function describeArgument(value: unknown): string {
  if (value instanceof Error) {
    return `${value.name}: ${value.message}`;
  }
  return typeof value === "object" && value !== null ? Object.prototype.toString.call(value) : String(value);
}
