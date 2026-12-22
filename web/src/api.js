let onSignedOut = () => {};

/** Called when the server says the session is gone, for example after it expired. */
export function setSignedOutHandler(handler) {
  onSignedOut = handler;
}

const readCsrfCookie = () => document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1];

/** Logging out, also in another tab, deletes the cookie. Any request brings a new one. */
async function csrfToken() {
  if (!readCsrfCookie()) await fetch("/api/auth/me");
  return readCsrfCookie() ?? "";
}

async function request(path, options = {}) {
  const headers = {};
  // A URLSearchParams body is a form; the browser sets that content type itself.
  if (typeof options.body === "string") headers["Content-Type"] = "application/json";
  // Proves the request comes from this page: other sites cannot read our cookie.
  if (options.method) headers["X-XSRF-TOKEN"] = await csrfToken();

  const response = await fetch(`/api${path}`, { ...options, headers });
  if (!response.ok) {
    if (response.status === 401 && !path.startsWith("/auth/")) onSignedOut();
    const error = new Error(`${options.method || "GET"} ${path} failed with ${response.status}`);
    error.status = response.status;
    throw error;
  }
  return response.status === 204 ? null : response.json();
}

export const api = {
  me: () => request("/auth/me"),
  signup: (email, password) =>
    request("/auth/signup", { method: "POST", body: JSON.stringify({ email, password }) }),
  authOptions: () => request("/auth/options"),
  loginAsDemo: () => request("/auth/demo", { method: "POST" }),
  login: (email, password) =>
    request("/auth/login", { method: "POST", body: new URLSearchParams({ email, password }) }),
  logout: () => request("/auth/logout", { method: "POST" }),
  listProjects: () => request("/projects"),
  createProject: (name) => request("/projects", { method: "POST", body: JSON.stringify({ name }) }),
  getProject: (projectId) => request(`/projects/${projectId}`),
  renameProject: (projectId, name) =>
    request(`/projects/${projectId}`, { method: "PATCH", body: JSON.stringify({ name }) }),
  deleteProject: (projectId) => request(`/projects/${projectId}`, { method: "DELETE" }),
  /** Returns { key }. It cannot be read again later. */
  createUploadKey: (projectId) => request(`/projects/${projectId}/upload-key`, { method: "POST" }),
  listSourceMaps: (projectId) => request(`/projects/${projectId}/sourcemaps`),
  /** Returns { items, total, page, size }. Pages count from 0. */
  listIssues: (projectId, { status, q, page }) => {
    const params = new URLSearchParams({ page });
    if (status) params.set("status", status);
    if (q) params.set("q", q);
    return request(`/projects/${projectId}/issues?${params}`);
  },
  getIssue: (issueId) => request(`/issues/${issueId}`),
  setIssueStatus: (issueId, status) =>
    request(`/issues/${issueId}`, { method: "PATCH", body: JSON.stringify({ status }) }),
  listEvents: (issueId) => request(`/issues/${issueId}/events`),
};

/** The string a site pastes into Argus.init(). Mirrors parseDsn() in the SDK. */
export function dsnFor(project) {
  // The built dashboard is served by the server itself; in development the server has its own port.
  const sameServer = import.meta.env.DEV ? "http://localhost:8080" : window.location.origin;
  const url = new URL(import.meta.env.VITE_INGEST_URL || sameServer);
  return `${url.protocol}//${project.publicKey}@${url.host}/${project.id}`;
}

/** The SDK's example page with the DSN filled in. Only the built dashboard has it next to it. */
export function testPageFor(project) {
  return import.meta.env.DEV ? null : `/sdk/examples/index.html?dsn=${encodeURIComponent(dsnFor(project))}`;
}

const relative = new Intl.RelativeTimeFormat("en", { numeric: "auto" });
const STEPS = [
  ["day", 86400],
  ["hour", 3600],
  ["minute", 60],
];

export function timeAgo(iso) {
  const seconds = Math.round((new Date(iso).getTime() - Date.now()) / 1000);
  for (const [unit, size] of STEPS) {
    if (Math.abs(seconds) >= size) {
      return relative.format(Math.round(seconds / size), unit);
    }
  }
  return "just now";
}
