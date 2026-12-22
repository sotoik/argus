import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    // The dashboard calls /api/... on its own origin; Vite forwards it to Spring Boot.
    proxy: {
      "/api": process.env.API_URL || "http://localhost:8080",
    },
  },
});
