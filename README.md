# Argus

A small error tracker: a browser SDK reports uncaught errors, a server groups
them into issues, and a dashboard shows what is breaking and how often.

```
 browser page                server (Spring Boot)                dashboard (Vue)
┌──────────────┐  POST    ┌─────────────────────────┐   GET    ┌───────────────┐
│ argus-sdk    │ ───────► │ ingest → fingerprint →  │ ◄─────── │ issues, stack │
│ (TypeScript) │  event   │ upsert issue, add event │   /api   │ traces, status│
└──────────────┘          └───────────┬─────────────┘          └───────────────┘
                                      │
                                 PostgreSQL
```

| Folder    | What it is                                   | Stack                               |
|-----------|----------------------------------------------|-------------------------------------|
| `sdk/`    | Captures errors in the browser and sends them | TypeScript, tsup, Vitest            |
| `server/` | Ingest API, grouping, dashboard API           | Java 21, Spring Boot 4, PostgreSQL, Flyway |
| `web/`    | Dashboard                                     | Vue 3, Vite, plain JavaScript       |

## How grouping works

Every event gets a fingerprint: a SHA-256 of the exception type plus the
function and file of the top five stack frames. Events with the same
fingerprint belong to the same issue.

- Line and column numbers are left out, so editing a file does not split an issue.
- The origin and query string are stripped from file URLs, so the same bundle
  on staging and production groups together.
- With no stack trace, the message is used with numbers masked
  (`User 41 not found` and `User 97 not found` are one issue).

The issue row is created or counted with one `INSERT ... ON CONFLICT DO UPDATE`,
so simultaneous identical errors cannot create duplicates. A resolved issue that
receives a new event is reopened.

See `server/src/main/java/dev/argus/server/ingest/Fingerprinter.java`.

## Run it

Needs JDK 21, Node 20+, and Docker.

```sh
docker compose up -d                 # PostgreSQL on localhost:5432

cd server && ./mvnw spring-boot:run  # API on http://localhost:8080
cd web && npm install && npm run dev # dashboard on http://localhost:5173
cd sdk && npm install && npm run build
```

Then:

1. Open http://localhost:5173, create a project, copy its DSN.
2. Open `sdk/examples/index.html` in a browser, paste the DSN, click the buttons.
3. Watch the issues appear in the dashboard.

## Use the SDK

```ts
import * as Argus from "argus-sdk";

Argus.init({ dsn: "http://<key>@localhost:8080/1", release: "1.4.2" });

// Uncaught errors and unhandled promise rejections are reported automatically.
// Report a handled one yourself:
try {
  riskyThing();
} catch (error) {
  Argus.captureException(error);
}

Argus.addBreadcrumb("ui.click", "Save button");
```

## Tests

```sh
cd server && ./mvnw test   # unit tests + end-to-end tests against a real Postgres (Testcontainers, needs Docker)
cd sdk && npm test
```

## API

| Method | Path                                  | Purpose                                   |
|--------|---------------------------------------|-------------------------------------------|
| POST   | `/api/ingest/{projectId}/events`      | SDK endpoint. Header `X-Argus-Key`.   |
| GET    | `/api/projects`                       | List projects                             |
| POST   | `/api/projects`                       | Create project, returns its public key    |
| GET    | `/api/projects/{id}`                  | One project                               |
| PATCH  | `/api/projects/{id}`                  | Rename                                    |
| DELETE | `/api/projects/{id}`                  | Delete with all its issues and events     |
| GET    | `/api/projects/{id}/issues`           | Issues, newest activity first. Optional: `status`, `q` (search), `page` (from 0), `size` (max 100) |
| GET    | `/api/issues/{id}`                    | One issue                                 |
| PATCH  | `/api/issues/{id}`                    | Set status: `UNRESOLVED`, `RESOLVED`, `IGNORED` |
| GET    | `/api/issues/{id}/events`             | Latest 50 events of an issue              |

## Not built yet

- **Login.** The dashboard API has no authentication. Do not expose it to the internet as is.
- **Rate limiting** on the ingest endpoint.
- **Queue** between ingest and processing. Ingest writes to the database directly for now.
- **Source maps.** Stack traces from minified bundles show minified names.
- **Alerts**, live event stream, event retention, automatic breadcrumbs (clicks, fetch, console).
