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

### Source maps

Production code is minified, so a crash is reported at a place like
`index-_7tXHWEg.js:2:2792`. The Vite plugin sends the source maps of every production
build to Argus. When an error arrives, the server looks up where it happened in your own code:

```
E   index-CG_RRwTd.js:2:2793   →   calculateTotal   src/checkout.js:3   return order.cart.total * 1.2;
nt  index-CG_RRwTd.js:2:2826   →   submitOrder      src/checkout.js:7   const total = calculateTotal(order);
```

Translated errors are grouped by the original places, so a bug stays one issue across deploys
even though every build has new file names and minified names.

```js
// vite.config.js
import { argusSourcemaps } from "argus-sdk/vite";

export default defineConfig({
  plugins: [argusSourcemaps({ dsn: "http://<key>@localhost:8080/1", release: "1.4.2" })],
});
```

Create an upload key on the project's **Source maps** page and set it as `ARGUS_UPLOAD_KEY`
where the site is built. Unlike the key in the DSN, this one is secret.

- The maps are deleted after the upload, so your source code does not end up on your public
  site. If you set `build.sourcemap` yourself, the plugin leaves them alone.
- The SDK takes the release from the plugin, so it is set in one place. Change it with every deploy.
- Without a key, or when Argus cannot be reached, the build still succeeds and prints a warning.
- Argus keeps the maps of the last 10 releases of each project.
- Errors are translated when they arrive, so the maps have to be there first. The original report
  is stored next to the translation.
- A map holds positions, not function names. The name is read from the line that calls the
  function; where that is not possible, the minified name is shown and left out of the grouping.

The decoder is written from the [specification](https://tc39.es/ecma426/), without a library: see
`server/src/main/java/dev/argus/server/sourcemap/SourceMap.java`.

## Flood protection

One broken page can throw thousands of errors a minute, so there is a limit on both sides.

| Where  | Limit                                                          | Setting (environment variable)        |
|--------|----------------------------------------------------------------|---------------------------------------|
| SDK    | The same error once every 5 seconds, 30 events a minute in all | -                                     |
| Server | 300 events a minute per project                                | `ARGUS_LIMITS_INGESTPERMINUTE`        |
| Server | 20 logins per 15 minutes and address                           | `ARGUS_LIMITS_LOGINSPER15MINUTES`     |
| Server | 10 sign-ups an hour per address                                | `ARGUS_LIMITS_SIGNUPSPERHOUR`         |
| Server | 256 KB per request, 20 MB per source map                       | -                                     |
| Server | 200 MB of source maps per project, compressed                  | `ARGUS_LIMITS_SOURCEMAPMEGABYTESPERPROJECT` |

Over a limit the server answers `429` with `Retry-After`, and the SDK stays quiet for
that long. Skipped events are not counted, so during a flood an issue's event count is
lower than the number of times the error really happened.

The counters live in memory, so they are per server and reset on restart. Behind a
reverse proxy, set `SERVER_FORWARDHEADERSSTRATEGY=native`; otherwise all visitors share
the proxy's address and its login limit.

## Accounts

Anyone can sign up, and each account sees only its own projects. Someone else's
project or issue answers 404, exactly like one that does not exist.

- Passwords are hashed with BCrypt. The dashboard uses a session cookie and a CSRF token.
- The ingest endpoint needs no login: the SDK runs in visitors' browsers and
  identifies its project with the public key from the DSN.
- Sessions live in memory, so restarting the server signs everyone out.
- Projects created before accounts existed go to the first person who signs up.

## Try it

Needs only Docker:

```sh
docker compose --profile demo up --build
```

Open http://localhost:8080 and choose **Explore the demo**. It is a read-only account with
sample errors. "Send test errors to this project" opens a page with buttons that break in
different ways, so you can watch real errors arrive.

## Put it online

The [Dockerfile](Dockerfile) builds one image with the server, the dashboard and the test
page. It needs a PostgreSQL database and fits in 512 MB of memory.

| Environment variable                | For a public demo                                            |
|-------------------------------------|--------------------------------------------------------------|
| `DB_URL`, `DB_USER`, `DB_PASSWORD`  | The database. `DB_URL` looks like `jdbc:postgresql://host:5432/name` |
| `PORT`                              | Usually set by the host. Default 8080                        |
| `ARGUS_DEMO_ENABLED`                | `true`: adds the demo account and resets it every 30 minutes |
| `ARGUS_SIGNUP_ENABLED`              | `false`: strangers cannot create accounts                    |
| `ARGUS_LIMITS_INGESTPERMINUTE`      | `30`: keeps the database small between resets                |
| `SERVER_FORWARDHEADERSSTRATEGY`     | `native`: the host's proxy handles HTTPS                     |

Run a single instance: sessions and rate limits live in memory.

## Develop

Needs JDK 21, Node 20+, and Docker.

```sh
docker compose up -d                 # PostgreSQL on localhost:5432

cd server && ./mvnw spring-boot:run  # API on http://localhost:8080
cd web && npm install && npm run dev # dashboard on http://localhost:5173
cd sdk && npm install && npm run build
```

Then:

1. Open http://localhost:5173, sign up, create a project, copy its DSN.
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

// Add a step that only your code knows about:
Argus.addBreadcrumb("cart", "Coupon applied");
```

### Breadcrumbs

Every event carries the last 30 things that happened before it. These are recorded automatically:

| Kind         | Example                        |
|--------------|--------------------------------|
| `clicks`     | `button "Pay now"`             |
| `requests`   | `POST /api/payments 504`       |
| `navigation` | `/cart -> /checkout`           |
| `console`    | `Could not load the cart 500` (`console.error` and `console.warn`) |

Breadcrumbs never contain typed text, request or response bodies, or query strings. Two
things to know: button and link labels are recorded as shown, and so is the text your site
logs to the console. Switch kinds off if those can hold personal data:

```ts
Argus.init({ dsn, autoBreadcrumbs: { console: false } }); // or `false` for none
```

If you load the SDK with a `<script>` tag from another address, such as a CDN, add the
attribute: `<script src="..." crossorigin>`. Without it browsers hide errors that pass
through the script, so the SDK leaves `fetch` alone and records no `fetch` requests.

The event itself includes the full address of the page, with its query string.

## Tests

```sh
cd server && ./mvnw test   # unit tests + end-to-end tests against a real Postgres (Testcontainers, needs Docker)
cd sdk && npm test
```

## API

Everything except ingest, source map uploads, sign-up and login needs a session. Requests that change
something also need the `XSRF-TOKEN` cookie repeated in an `X-XSRF-TOKEN` header.

| Method | Path                                  | Purpose                                   |
|--------|---------------------------------------|-------------------------------------------|
| POST   | `/api/ingest/{projectId}/events`      | SDK endpoint. Header `X-Argus-Key`.   |
| POST   | `/api/auth/signup`                    | Create an account (JSON `email`, `password`) |
| POST   | `/api/auth/login`                     | Log in (form fields `email`, `password`)  |
| POST   | `/api/auth/logout`                    | Log out                                   |
| GET    | `/api/auth/me`                        | The signed-in account                     |
| GET    | `/api/projects`                       | List your projects                             |
| POST   | `/api/projects`                       | Create project, returns its public key    |
| GET    | `/api/projects/{id}`                  | One project                               |
| PATCH  | `/api/projects/{id}`                  | Rename                                    |
| DELETE | `/api/projects/{id}`                  | Delete with all its issues and events     |
| GET    | `/api/projects/{id}/issues`           | Issues, newest activity first. Optional: `status`, `q` (search), `page` (from 0), `size` (max 100) |
| GET    | `/api/issues/{id}`                    | One issue                                 |
| POST   | `/api/projects/{id}/upload-key`       | New upload key, replaces the old one      |
| GET    | `/api/projects/{id}/sourcemaps`       | Releases with uploaded source maps        |
| PUT    | `/api/sourcemaps/{projectId}?release=&file=` | Used by the Vite plugin. Header `X-Argus-Upload-Key`. |
| PATCH  | `/api/issues/{id}`                    | Set status: `UNRESOLVED`, `RESOLVED`, `IGNORED` |
| GET    | `/api/issues/{id}/events`             | Latest 50 events of an issue              |

## Not built yet

- **Password reset and email verification.** Both need an email service.
- **Teams.** A project belongs to one account and cannot be shared yet.
- **Queue** between ingest and processing. Ingest writes to the database directly for now.
- **Original stack traces in the dashboard.** The API returns them (`originalFrames`), but an issue's page still shows the minified ones.
- **Alerts**, live event stream, event retention.
