import { createServer, type IncomingMessage, type Server } from "node:http";
import { existsSync } from "node:fs";
import { mkdtemp, mkdir, readdir, readFile, realpath, rm, writeFile } from "node:fs/promises";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { build, type InlineConfig } from "vite";
import { argusSourcemaps, type SourcemapOptions } from "../src/vite";

interface Upload {
  method: string;
  path: string;
  release: string | null;
  file: string | null;
  key: IncomingMessage["headers"][string];
  map: { version: number; sources: string[]; sourcesContent: string[] };
}

let root: string;
let server: Server;
let uploads: Upload[];
let answer: { status: number; body?: string };
let warnings: string[];

beforeEach(async () => {
  // realpath: the temp folder of macOS is a link, which confuses Vite.
  root = await realpath(await mkdtemp(join(tmpdir(), "argus-vite-")));
  await mkdir(join(root, "src"));
  await writeFile(join(root, "index.html"), `<script type="module" src="/src/main.js"></script>`);
  await writeFile(
    join(root, "src/main.js"),
    `import "./style.css";
     import("./cart.js").then((cart) => cart.show());
     document.title = typeof __ARGUS_RELEASE__ === "string" ? __ARGUS_RELEASE__ : "none";`,
  );
  await writeFile(join(root, "src/cart.js"), `export function show() { throw new Error("cart is broken"); }`);
  await writeFile(join(root, "src/style.css"), `body { color: red }`);

  uploads = [];
  warnings = [];
  answer = { status: 204 };
  server = createServer((request, response) => {
    const chunks: Buffer[] = [];
    request.on("data", (chunk: Buffer) => chunks.push(chunk));
    request.on("end", () => {
      const url = new URL(request.url!, "http://localhost");
      uploads.push({
        method: request.method!,
        path: url.pathname,
        release: url.searchParams.get("release"),
        file: url.searchParams.get("file"),
        key: request.headers["x-argus-upload-key"],
        map: JSON.parse(Buffer.concat(chunks).toString()),
      });
      response.writeHead(answer.status, { "Content-Type": "application/problem+json" }).end(answer.body);
    });
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
});

afterEach(async () => {
  vi.unstubAllEnvs();
  server.closeAllConnections();
  await new Promise((resolve) => server.close(resolve));
  await rm(root, { recursive: true, force: true });
});

async function run(options: Partial<SourcemapOptions> = {}, config: InlineConfig = {}): Promise<string[]> {
  const { port } = server.address() as AddressInfo;
  const warn = (message: string): number => warnings.push(message);
  await build({
    root,
    configFile: false,
    ...config,
    customLogger: {
      info: () => {},
      warn,
      warnOnce: warn,
      error: warn,
      clearScreen: () => {},
      hasErrorLogged: () => false,
      hasWarned: false,
    },
    plugins: [
      argusSourcemaps({ dsn: `http://abc@127.0.0.1:${port}/7`, release: "1.4.2", uploadKey: "secret", ...options }),
    ],
  });
  return (await readdir(join(root, "dist/assets"))).sort();
}

describe("argusSourcemaps", () => {
  it("uploads the map of every script under the address of the built file", async () => {
    const built = await run();
    const scripts = built.filter((name) => name.endsWith(".js"));

    expect(scripts).toHaveLength(2);
    expect(uploads.map((u) => u.file).sort()).toEqual(scripts.map((name) => `/assets/${name}`));
    for (const upload of uploads) {
      expect(upload).toMatchObject({ method: "PUT", path: "/api/sourcemaps/7", release: "1.4.2", key: "secret" });
      expect(upload.map.version).toBe(3);
    }
    const cart = uploads.find((u) => u.file!.includes("cart"))!;
    expect(cart.map.sources).toEqual(["../../src/cart.js"]);
    expect(cart.map.sourcesContent[0]).toContain("cart is broken");
    expect(warnings).toEqual([]);
  });

  it("leaves no map, and no mention of one, in the files that get deployed", async () => {
    const built = await run();

    expect(built.filter((name) => name.endsWith(".map"))).toEqual([]);
    for (const name of built) {
      expect(await readFile(join(root, "dist/assets", name), "utf8")).not.toContain("sourceMappingURL");
    }
  });

  it("tells the SDK the release", async () => {
    const built = await run();
    const main = built.find((name) => name.startsWith("index") && name.endsWith(".js"))!;

    expect(await readFile(join(root, "dist/assets", main), "utf8")).toContain("1.4.2");
  });

  it("keeps maps that the project itself asked for", async () => {
    const built = await run({}, { build: { sourcemap: true } });

    expect(built.filter((name) => name.endsWith(".js.map"))).toHaveLength(2);
    expect(uploads).toHaveLength(2);
  });

  it("follows Vite's base, and urlPrefix over that", async () => {
    await run({}, { base: "/shop/" });
    expect(uploads.every((u) => u.file!.startsWith("/shop/assets/"))).toBe(true);

    uploads = [];
    await run({ urlPrefix: "https://cdn.example/x" }, { base: "./" });
    expect(uploads.every((u) => u.file!.startsWith("https://cdn.example/x/assets/"))).toBe(true);
  });

  it("builds normally and only warns without a key", async () => {
    vi.stubEnv("ARGUS_UPLOAD_KEY", undefined);
    const built = await run({ uploadKey: undefined });

    expect(built.some((name) => name.endsWith(".map"))).toBe(false);
    expect(uploads).toEqual([]);
    expect(warnings.join()).toContain("No upload key");
  });

  it("takes the key from the environment", async () => {
    vi.stubEnv("ARGUS_UPLOAD_KEY", "from-env");
    await run({ uploadKey: undefined });

    expect(uploads[0]!.key).toBe("from-env");
  });

  it("finishes the build and removes the maps when the server refuses them", async () => {
    answer = { status: 401, body: JSON.stringify({ detail: "Unknown project or upload key" }) };
    const built = await run();

    expect(built.some((name) => name.endsWith(".map"))).toBe(false);
    expect(warnings.join()).toContain("Uploaded 0 of 2 source maps to Argus: Unknown project or upload key");
    expect(warnings.join()).not.toContain("secret");
  });

  it("finishes the build when the server is down", async () => {
    await run({ dsn: "http://abc@127.0.0.1:1/7" });

    expect(existsSync(join(root, "dist/index.html"))).toBe(true);
    expect(warnings.join()).toMatch(/Uploaded 0 of 2 source maps to Argus: fetch failed/);
  });
});
