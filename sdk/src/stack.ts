import type { Frame } from "./types";

// Error.stack is a plain string and every browser engine formats it differently:
//
//   Chrome, Edge, Node:   "    at render (https://site/app.js:10:5)"
//                         "    at https://site/app.js:10:5"
//   Firefox, Safari:      "render@https://site/app.js:10:5"
//                         "@https://site/app.js:10:5"
//
// These two patterns cover both families.
const CHROME_LINE = /^\s*at (?:(.+?) \()?(.+?):(\d+):(\d+)\)?\s*$/;
const FIREFOX_LINE = /^\s*(.*?)@(.+?):(\d+):(\d+)\s*$/;

const MAX_FRAMES = 50;

/** Turns Error.stack into structured frames, most recent call first. Lines it cannot read are skipped. */
export function parseStack(stack: string | undefined): Frame[] {
  if (!stack) {
    return [];
  }

  const frames: Frame[] = [];
  for (const line of stack.split("\n")) {
    const match = CHROME_LINE.exec(line) ?? FIREFOX_LINE.exec(line);
    if (!match) {
      continue; // the "TypeError: message" header line, or a format we do not know
    }
    // match[1] is the function name. It is missing for anonymous functions.
    const [, fn, file, lineNumber, column] = match;
    frames.push({
      function: cleanFunctionName(fn),
      file,
      line: Number(lineNumber),
      column: Number(column),
    });
    if (frames.length === MAX_FRAMES) {
      break;
    }
  }
  return frames;
}

function cleanFunctionName(name: string | undefined): string | undefined {
  if (!name) {
    return undefined;
  }
  // Chrome prefixes some frames: "async loadUser", "new Widget".
  const cleaned = name.replace(/^(async|new) /, "").trim();
  return cleaned === "" || cleaned === "<anonymous>" ? undefined : cleaned;
}
