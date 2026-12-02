import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// No loadEnv here. The Firebase config is hardcoded in packages/firebase, and a
// loadEnv(mode, cwd, "") would pull in every environment variable (including
// the updater signing key in a release shell), one careless `define` away from
// the bundle. Vite still exposes VITE_* variables (VITE_PARROT_DEBUG/TOUR) on
// import.meta.env by itself.
export default defineConfig({
  plugins: [react()],
  build: {
    rollupOptions: {
      input: { main: "index.html", parrot: "parrot.html" },
    },
  },
  define: {
    "process.env": {},
  },
});
