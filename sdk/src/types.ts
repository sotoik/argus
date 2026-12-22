// The wire format sent to the server. This is the contract between sdk/ and
// server/: it mirrors EventPayload.java, and a change here needs the matching
// change there.
//
// Coming from Java: an `interface` here describes the shape of a plain object.
// Nothing "implements" it. Any object with these fields is an EventPayload.

// A union of string literals. Like a Java enum, but the values are just strings.
export type Level = "error" | "warning" | "info";

export interface Frame {
  // `?` marks a field as optional: its type is `string | undefined`.
  function?: string;
  file?: string;
  line?: number;
  column?: number;
}

export interface ExceptionInfo {
  type: string;
  message: string;
  /** Most recent call first. */
  frames: Frame[];
}

export interface Breadcrumb {
  timestamp: string;
  category: string;
  message: string;
}

export interface EventPayload {
  timestamp: string;
  level: Level;
  platform: "browser";
  release?: string;
  environment?: string;
  exception: ExceptionInfo;
  breadcrumbs: Breadcrumb[];
  // Record<K, V> is an object used as a map, like Map<String, String> in Java.
  tags: Record<string, string>;
  request?: { url: string; userAgent: string };
}

/** What a transport may report back. `retryAfterMs` pauses the SDK: the server is refusing events. */
export interface TransportResult {
  retryAfterMs?: number;
}

/** Sends one event. Swappable so tests can capture events instead of using the network. */
export type Transport = (
  endpoint: string,
  publicKey: string,
  event: EventPayload,
) => Promise<TransportResult | void>;

/** What to record automatically. Everything is on unless set to false. */
export interface AutoBreadcrumbs {
  clicks?: boolean;
  /** fetch and XMLHttpRequest: method, address without query string, and status. */
  requests?: boolean;
  navigation?: boolean;
  /** console.error and console.warn. Turn off if your site logs personal data. */
  console?: boolean;
}

export interface InitOptions {
  /** Copied from the project page in the dashboard, e.g. "http://<key>@localhost:8080/1". */
  dsn: string;
  /** Default: the release given to the Vite plugin, if the site is built with it. */
  release?: string;
  environment?: string;
  tags?: Record<string, string>;
  /** How many breadcrumbs to keep. Older ones are dropped. Default 30, at most 100. */
  maxBreadcrumbs?: number;
  /** Set to false to record none of them, or to an object to pick. Default: all. */
  autoBreadcrumbs?: boolean | AutoBreadcrumbs;
  /** Set to false to stop the SDK from listening for uncaught errors. Default true. */
  captureGlobalErrors?: boolean;
  transport?: Transport;
}
