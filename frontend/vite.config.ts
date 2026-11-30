import { defineConfig } from "vitest/config";
import react from "@vitejs/plugin-react";
const backend = process.env.DEVMIND_BACKEND_URL || "http://localhost:8080";
export default defineConfig({
  plugins: [react()],
  server: { proxy: { "/api": backend, "/actuator": backend } },
  test: {
    environment: "jsdom",
    setupFiles: ["./src/test/setup.ts"],
    include: ["src/**/*.test.{ts,tsx}"],
  },
});
