import { describe, expect, it } from "vitest";
import { parseStack } from "../src/stack";

describe("parseStack", () => {
  it("reads Chrome stacks", () => {
    const stack = [
      "TypeError: Cannot read properties of undefined (reading 'name')",
      "    at render (https://app.example/assets/app.js:10:5)",
      "    at async loadUser (https://app.example/assets/app.js:22:3)",
      "    at new Widget (https://app.example/assets/widget.js:4:11)",
      "    at https://app.example/assets/app.js:90:1",
    ].join("\n");

    expect(parseStack(stack)).toEqual([
      { function: "render", file: "https://app.example/assets/app.js", line: 10, column: 5 },
      { function: "loadUser", file: "https://app.example/assets/app.js", line: 22, column: 3 },
      { function: "Widget", file: "https://app.example/assets/widget.js", line: 4, column: 11 },
      { function: undefined, file: "https://app.example/assets/app.js", line: 90, column: 1 },
    ]);
  });

  it("reads Firefox and Safari stacks", () => {
    const stack = [
      "render@https://app.example/assets/app.js:10:5",
      "@https://app.example/assets/app.js:90:1",
    ].join("\n");

    expect(parseStack(stack)).toEqual([
      { function: "render", file: "https://app.example/assets/app.js", line: 10, column: 5 },
      { function: undefined, file: "https://app.example/assets/app.js", line: 90, column: 1 },
    ]);
  });

  it("reads Windows file paths from Node", () => {
    expect(parseStack("Error: x\n    at run (C:\\work\\app.js:3:7)")).toEqual([
      { function: "run", file: "C:\\work\\app.js", line: 3, column: 7 },
    ]);
  });

  it("returns no frames for a missing or unreadable stack", () => {
    expect(parseStack(undefined)).toEqual([]);
    expect(parseStack("Error: just a message")).toEqual([]);
  });

  it("parses the stack of a real thrown error", () => {
    function thrower(): never {
      throw new Error("real");
    }
    try {
      thrower();
    } catch (error) {
      const frames = parseStack((error as Error).stack);
      expect(frames[0]?.function).toBe("thrower");
      expect(frames[0]?.line).toBeGreaterThan(0);
    }
  });
});
