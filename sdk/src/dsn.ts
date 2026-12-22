export interface Dsn {
  publicKey: string;
  /** Full URL events are POSTed to. */
  endpoint: string;
}

/**
 * A DSN packs everything the SDK needs into one string:
 *
 *   http://<publicKey>@<host>/<projectId>
 *
 * The key identifies the project. It ships inside client code, so it is not a secret.
 */
export function parseDsn(dsn: string): Dsn {
  let url: URL;
  try {
    url = new URL(dsn);
  } catch {
    throw new Error(`Faultline: invalid DSN "${dsn}"`);
  }

  const publicKey = url.username;
  const projectId = url.pathname.replace(/^\/+|\/+$/g, "");
  if (!publicKey || !/^\d+$/.test(projectId)) {
    throw new Error(`Faultline: invalid DSN "${dsn}", expected http://<key>@<host>/<projectId>`);
  }

  return {
    publicKey,
    endpoint: `${url.protocol}//${url.host}/api/ingest/${projectId}/events`,
  };
}
