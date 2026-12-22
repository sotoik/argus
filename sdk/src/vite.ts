import { readFile, rm } from "node:fs/promises";
import { join } from "node:path";
import type { Plugin } from "vite";
import { parseDsn } from "./dsn";

export interface SourcemapOptions {
  /** The same DSN as in Argus.init(). It says which server and project. */
  dsn: string;
  /** Names this version of your site. Argus.init() picks it up, so you set it only here. */
  release: string;
  /** Secret, from the project's source maps page. Default: the ARGUS_UPLOAD_KEY environment variable. */
  uploadKey?: string;
  /** Where the built files are served from, when that differs from Vite's `base`. */
  urlPrefix?: string;
}

const PARALLEL_UPLOADS = 4;
const TIMEOUT_MS = 60_000;

/**
 * Sends the source maps of a production build to Argus and then deletes them, so
 * your source code does not end up on your public site.
 *
 * Without an upload key nothing changes, so builds on other machines keep working.
 * A failed upload is a warning: the error tracker being down must not stop a deploy.
 */
export function argusSourcemaps(options: SourcemapOptions): Plugin {
  const { endpoint } = parseDsn(options.dsn);
  const uploadUrl = endpoint.replace(/\/api\/ingest\/(\d+)\/events$/, "/api/sourcemaps/$1");
  const uploadKey = options.uploadKey ?? process.env.ARGUS_UPLOAD_KEY;

  let prefix = "/";
  /** We switched the maps on, so nobody else expects to find them. */
  let mapsAreOurs = false;
  let isServerBuild = false;

  return {
    name: "argus-sourcemaps",
    apply: "build",

    config(config) {
      mapsAreOurs = !!uploadKey && !config.build?.sourcemap;
      return {
        define: { __ARGUS_RELEASE__: JSON.stringify(options.release) },
        // "hidden": maps are written, but the public files do not mention them.
        build: mapsAreOurs ? { sourcemap: "hidden" } : {},
      };
    },

    configResolved(config) {
      isServerBuild = !!config.build.ssr;
      prefix = options.urlPrefix ?? config.base;
      // Vite writes a relative base as "./" or "". Then only urlPrefix can tell a subfolder.
      if (prefix === "" || prefix === "./") prefix = "/";
      if (!prefix.endsWith("/")) prefix += "/";
      if (!uploadKey) {
        config.logger.warn("[argus] No upload key, so source maps are not uploaded. Set ARGUS_UPLOAD_KEY.");
      } else if (config.build.sourcemap === "inline") {
        config.logger.warn('[argus] build.sourcemap is "inline", so there are no map files to upload.');
      }
    },

    async writeBundle(output, bundle) {
      const folder = output.dir;
      if (!uploadKey || !folder || isServerBuild) {
        return;
      }
      const maps = Object.keys(bundle).filter((name) => /\.[cm]?js\.map$/.test(name));
      const problems = new Set<string>();
      let uploaded = 0;

      const waiting = [...maps];
      const worker = async (): Promise<void> => {
        for (let name = waiting.shift(); name !== undefined; name = waiting.shift()) {
          try {
            await upload(prefix + name.replace(/\.map$/, ""), await readFile(join(folder, name)));
            uploaded++;
          } catch (error) {
            problems.add(describe(error));
          }
        }
      };
      await Promise.all(Array.from({ length: PARALLEL_UPLOADS }, worker));

      if (mapsAreOurs) {
        // Also after a failure, and for CSS too: these must never be deployed.
        const all = Object.keys(bundle).filter((name) => name.endsWith(".map"));
        await Promise.all(all.map((name) => rm(join(folder, name), { force: true })));
      }
      if (problems.size > 0) {
        this.warn(`Uploaded ${uploaded} of ${maps.length} source maps to Argus: ${[...problems].join("; ")}`);
      } else {
        this.info(`Uploaded ${uploaded} source map${uploaded === 1 ? "" : "s"} to Argus for release ${options.release}`);
      }
    },
  };

  async function upload(file: string, map: Uint8Array): Promise<void> {
    const query = new URLSearchParams({ release: options.release, file });
    const response = await fetch(`${uploadUrl}?${query}`, {
      method: "PUT",
      headers: { "Content-Type": "application/json", "X-Argus-Upload-Key": uploadKey! },
      body: map as BodyInit,
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    if (!response.ok) {
      const problem = (await response.json().catch(() => ({}))) as { detail?: string };
      throw new Error(problem.detail ?? `the server answered ${response.status}`);
    }
  }
}

/** Node says only "fetch failed" and puts the reason, such as ECONNREFUSED, in `cause`. */
function describe(error: unknown): string {
  if (!(error instanceof Error)) {
    return String(error);
  }
  const { cause } = error as { cause?: { code?: string; message?: string } };
  return cause ? `${error.message} (${cause.code ?? cause.message})` : error.message;
}
