import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
const backendPort = process.env.HMJAI_BACKEND_PORT ?? "8080";
if (!/^\d+$/.test(backendPort) || Number(backendPort) < 1 || Number(backendPort) > 65535) {
  throw new Error("HMJAI_BACKEND_PORT must be a port between 1 and 65535");
}
const backendTarget = `http://127.0.0.1:${backendPort}`;
export default defineConfig({
  plugins: [react()],
  server: {
    proxy: { "/api": { target: backendTarget, changeOrigin: true }, "/actuator": { target: backendTarget, changeOrigin: true } },
  },
  preview: {
    host: "127.0.0.1",
    port: 5173,
    strictPort: true,
    proxy: {
      "/api": { target: backendTarget, changeOrigin: true },
      "/actuator": { target: backendTarget, changeOrigin: true },
    },
  },
});
