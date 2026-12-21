import { defineConfig } from "vitest/config";
import react from "@vitejs/plugin-react";

const backendPort = Number(process.env.BACKEND_PORT ?? 8080);
const frontendPort = Number(process.env.FRONTEND_PORT ?? 5173);
if (![backendPort, frontendPort].every(p => Number.isInteger(p) && p > 0 && p <= 65535)) throw new Error("Invalid local application port");
export default defineConfig({
  plugins: [react()],
  server: {
    host: "127.0.0.1",
    port: frontendPort,
    strictPort: true,
    proxy: {
      "/api/v1": { target: `http://127.0.0.1:${backendPort}`, changeOrigin: false, headers: { "X-Forwarded-Proto": "https" } },
    },
  },
  preview: { port: 4173, strictPort: true },
  build: {
    outDir: "dist",
  },
  test: {
    environment: "jsdom",
    setupFiles: ["./src/test/setup.ts"],
    include: ["src/**/*.test.{ts,tsx}"],
    clearMocks: true,
  },
});
