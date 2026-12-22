import { defineConfig } from "tsup";

// tsup compiles src/ to plain JavaScript in dist/:
//   index.js        ES module, for bundlers (import ... from "argus-sdk")
//   index.cjs       CommonJS, for require()
//   index.global.js one file for a <script> tag, exposes window.Argus
//   vite.js, .cjs   the Vite plugin (import ... from "argus-sdk/vite"), runs in Node
//   *.d.ts          the types, so users of the package get autocomplete
//
// The build script empties dist/ first. `clean` would do it once per entry
// below, while the other one is already writing.
export default defineConfig([
  { entry: ["src/index.ts", "src/vite.ts"], format: ["esm", "cjs"], dts: true, sourcemap: true, splitting: false },
  { entry: ["src/index.ts"], format: ["iife"], globalName: "Argus", sourcemap: true },
]);
