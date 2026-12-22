import { defineConfig } from "tsup";

// tsup compiles src/ to plain JavaScript in dist/:
//   index.js        ES module, for bundlers (import ... from "faultline-sdk")
//   index.cjs       CommonJS, for require()
//   index.global.js one file for a <script> tag, exposes window.Faultline
//   index.d.ts      the types, so users of the package get autocomplete
export default defineConfig({
  entry: ["src/index.ts"],
  format: ["esm", "cjs", "iife"],
  globalName: "Faultline",
  dts: true,
  clean: true,
  sourcemap: true,
});
