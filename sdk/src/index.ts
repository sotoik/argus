import { recordBreadcrumbs, shorten } from "./breadcrumbs";
import { parseDsn, type Dsn } from "./dsn";
import { parseStack } from "./stack";
import { Throttle } from "./throttle";
import type { Breadcrumb, EventPayload, ExceptionInfo, InitOptions, Level, Transport } from "./types";

export type { AutoBreadcrumbs, Breadcrumb, EventPayload, ExceptionInfo, Frame, InitOptions, Level, Transport, TransportResult } from "./types";
export { parseStack } from "./stack";
export { parseDsn } from "./dsn";

/** Filled in by the Vite plugin (see vite.ts). Does not exist in other builds. */
declare const __ARGUS_RELEASE__: string | undefined;
const BUILT_RELEASE = typeof __ARGUS_RELEASE__ === "string" ? __ARGUS_RELEASE__ : undefined;

const DEFAULT_MAX_BREADCRUMBS = 30;

// The server refuses an event with anything longer, so cut it here rather than lose the event.
const MAX_BREADCRUMBS = 100;
const MAX_BREADCRUMB_LENGTH = 300;
const MAX_CATEGORY_LENGTH = 100;
const MAX_MESSAGE_LENGTH = 4000;
const MAX_URL_LENGTH = 2000;

const DEFAULT_RETRY_AFTER_MS = 60_000;

interface Client {
  dsn: Dsn;
  options: InitOptions;
  transport: Transport;
  breadcrumbs: Breadcrumb[];
  throttle: Throttle;
  removeListeners: () => void;
  stopRecording: () => void;
}

// `Client | undefined`: the compiler makes every function below deal with the
// "init() was never called" case before it can touch the client.
let client: Client | undefined;

/** Call once, as early as possible in the page. */
export function init(options: InitOptions): void {
  close();
  const dsn = parseDsn(options.dsn);
  const recording = options.autoBreadcrumbs ?? true;
  client = {
    dsn,
    options,
    transport: options.transport ?? fetchTransport,
    breadcrumbs: [],
    throttle: new Throttle(),
    removeListeners:
      options.captureGlobalErrors === false || typeof window === "undefined" ? () => {} : listenForGlobalErrors(),
    stopRecording:
      recording === false || typeof window === "undefined"
        ? () => {}
        : recordBreadcrumbs(recording === true ? {} : recording, dsn.endpoint, addBreadcrumb),
  };
}

/** Stops reporting, removes the global listeners and puts fetch, console and history back. */
export function close(): void {
  client?.removeListeners();
  client?.stopRecording();
  client = undefined;
}

/**
 * Reports an error you caught yourself:
 *
 *   try { save(); } catch (err) { Argus.captureException(err); }
 *
 * The parameter is `unknown` because JavaScript can throw anything, not just
 * Error objects: `throw "oops"` and `throw 42` are both legal.
 */
export function captureException(error: unknown, level: Level = "error"): void {
  send(toExceptionInfo(error), level);
}

/**
 * Records a step leading up to an error, sent with the next event. Clicks, requests, page
 * changes and console errors are recorded automatically; use this for what only you know.
 */
export function addBreadcrumb(category: string, message: string): void {
  if (!client) {
    return;
  }
  client.breadcrumbs.push({
    timestamp: new Date().toISOString(),
    category: shorten(category, MAX_CATEGORY_LENGTH),
    message: shorten(message, MAX_BREADCRUMB_LENGTH),
  });
  const max = Math.min(client.options.maxBreadcrumbs ?? DEFAULT_MAX_BREADCRUMBS, MAX_BREADCRUMBS);
  if (client.breadcrumbs.length > max) {
    client.breadcrumbs.splice(0, client.breadcrumbs.length - max);
  }
}

function send(exception: ExceptionInfo, level: Level): void {
  if (!client) {
    return;
  }
  const { throttle } = client;
  // Same level, type, message and stack: the same error again.
  if (!throttle.allow(JSON.stringify([level, exception]), performance.now())) {
    return;
  }
  const event: EventPayload = {
    timestamp: new Date().toISOString(),
    level,
    platform: "browser",
    release: client.options.release ?? BUILT_RELEASE,
    environment: client.options.environment,
    exception,
    breadcrumbs: [...client.breadcrumbs],
    tags: client.options.tags ?? {},
    request:
      typeof window === "undefined" ? undefined : { url: window.location.href.slice(0, MAX_URL_LENGTH), userAgent: navigator.userAgent },
  };

  // An error reporter must never break the page it is watching, and must never
  // report its own failures (that would loop). So: swallow everything.
  try {
    client
      .transport(client.dsn.endpoint, client.dsn.publicKey, event)
      .then((result) => {
        if (result?.retryAfterMs) {
          throttle.pause(result.retryAfterMs, performance.now());
        }
      })
      .catch(() => {});
  } catch {
    // ignore
  }
}

/** Narrows an `unknown` thrown value into the shape the server expects. */
export function toExceptionInfo(error: unknown): ExceptionInfo {
  // After this `instanceof` check the compiler knows `error` is an Error
  // inside the block, so .name / .message / .stack are allowed.
  if (error instanceof Error) {
    return {
      type: error.name || "Error",
      message: shorten(error.message, MAX_MESSAGE_LENGTH),
      frames: parseStack(error.stack),
    };
  }
  return {
    type: "NonError",
    message: shorten(describe(error), MAX_MESSAGE_LENGTH),
    frames: [],
  };
}

function describe(value: unknown): string {
  if (typeof value === "string") {
    return value;
  }
  try {
    return JSON.stringify(value) ?? String(value);
  } catch {
    return String(value); // circular structures, BigInt
  }
}

function listenForGlobalErrors(): () => void {
  // Uncaught exceptions. event.error is missing for errors thrown by scripts
  // from another origin, where the browser only reveals "Script error.".
  const onError = (event: ErrorEvent): void => {
    captureException(event.error ?? event.message);
  };
  // Promises that rejected with nobody listening: a failed fetch().then(...)
  // without .catch(), or a throw inside an async function nobody awaited.
  const onRejection = (event: PromiseRejectionEvent): void => {
    captureException(event.reason);
  };

  window.addEventListener("error", onError);
  window.addEventListener("unhandledrejection", onRejection);
  return () => {
    window.removeEventListener("error", onError);
    window.removeEventListener("unhandledrejection", onRejection);
  };
}

const fetchTransport: Transport = async (endpoint, publicKey, event) => {
  const response = await fetch(endpoint, {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Argus-Key": publicKey },
    body: JSON.stringify(event),
    // Lets the request finish even if the user navigates away right after the error.
    keepalive: true,
  });
  if (response.status !== 429) {
    return;
  }
  const seconds = Number(response.headers.get("Retry-After"));
  return { retryAfterMs: seconds > 0 ? seconds * 1000 : DEFAULT_RETRY_AFTER_MS };
};
