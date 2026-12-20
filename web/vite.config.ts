import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import { VitePWA } from 'vite-plugin-pwa';

const apiProxyTarget = process.env.VITE_API_PROXY_TARGET || 'http://localhost:8080';

export default defineConfig({
  plugins: [
    react(),
    VitePWA({
      strategies: 'injectManifest',
      srcDir: 'src',
      filename: 'sw.ts',
      registerType: 'autoUpdate',
      // Use our handcrafted web/public/manifest.webmanifest directly so manifest
      // URL, shortcuts, and icon declarations stay deterministic and visible.
      manifest: false,
      injectRegister: null,
      injectManifest: {
        globPatterns: ['**/*.{js,css,html,svg,png,ico,woff2,webmanifest}'],
        // Splash screens are large and only requested by iOS at install time;
        // exclude them from the SW precache so initial install stays tiny & fast.
        // config.js is generated at container startup for runtime API_BASE_URL overrides
        // and must never be precached or intercepted by the SW navigateFallback.
        globIgnores: ['**/splash/**', 'config.js', '**/config.js'],
      },
      devOptions: {
        enabled: false,
      },
    }),
  ],
  server: {
    port: 5173,
    host: true,
    proxy: {
      '/api': {
        target: apiProxyTarget,
        changeOrigin: true,
      },
    },
  },
  preview: {
    port: 4173,
    host: true,
  },
});
