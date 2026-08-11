import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

export default defineConfig({
  // Tailwind v4 is wired as a first-party Vite plugin. There is no tailwind.config.js and
  // no postcss.config.js in v4 - theme customisation lives in CSS via `@theme`, and content
  // detection is automatic, so the old `content: [...]` globs are gone. If you port a v3
  // config into this project expecting it to be read, it will be silently ignored.
  plugins: [react(), tailwindcss()],

  server: {
    port: 5173,
    // Proxying /api in development means the browser only ever talks to one origin, so no
    // CORS preflight is involved locally. The backend's CORS allow-list still matters for
    // real deployments where the frontend is served from a different origin - this proxy
    // makes dev convenient, it does not make the backend configuration optional.
    proxy: {
      '/api': {
        target: process.env.VITE_PROXY_TARGET ?? 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },

  build: {
    outDir: 'dist',
    sourcemap: true,
  },
});
