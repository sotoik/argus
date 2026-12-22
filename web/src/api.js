async function request(path, options = {}) {
  const response = await fetch(`/api${path}`, {
    ...options,
    headers: options.body ? { "Content-Type": "application/json" } : undefined,
  });
  if (!response.ok) {
    throw new Error(`${options.method || "GET"} ${path} failed with ${response.status}`);
  }
  return response.status === 204 ? null : response.json();
}

export const api = {
  listProjects: () => request("/projects"),
  createProject: (name) => request("/projects", { method: "POST", body: JSON.stringify({ name }) }),
  getProject: (projectId) => request(`/projects/${projectId}`),
  renameProject: (projectId, name) =>
    request(`/projects/${projectId}`, { method: "PATCH", body: JSON.stringify({ name }) }),
  deleteProject: (projectId) => request(`/projects/${projectId}`, { method: "DELETE" }),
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
export function dsnFor(project, serverUrl = import.meta.env.VITE_INGEST_URL || "http://localhost:8080") {
  const url = new URL(serverUrl);
  return `${url.protocol}//${project.publicKey}@${url.host}/${project.id}`;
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
