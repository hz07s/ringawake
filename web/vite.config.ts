import { readFileSync, readdirSync } from 'node:fs';
import { createHash } from 'node:crypto';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';
import type { Plugin } from 'vite';
import { BRAND } from './src/brand.ts';

/** Only its own files and its own server. No inline scripts or styles, no frames, no eval, no HTML built from text. */
export const HEADERS = {
  'Content-Security-Policy': [
    "default-src 'none'", "script-src 'self'", "style-src 'self'", "img-src 'self' data:", "font-src 'self'", "connect-src 'self'", "manifest-src 'self'", "worker-src 'self'",
    "base-uri 'none'", "form-action 'none'", "frame-ancestors 'none'", "require-trusted-types-for 'script'", 'trusted-types app',
  ].join('; '),
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'X-Frame-Options': 'DENY',
  'Cross-Origin-Opener-Policy': 'same-origin',
  'Permissions-Policy': 'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
};

/** The colors live in theme.css. What is outside of the page (manifest, browser bar) reads them from there. */
function backgrounds(): { light: string; dark: string } {
  const [, light, dark] = /--bg:\s*light-dark\((#\w+),\s*(#\w+)\)/.exec(readFileSync(new URL('src/theme.css', import.meta.url), 'utf8'))!;
  return { light: light!, dark: dark! };
}

/** The files that surround the page: manifest, service worker with the list of what it keeps, and headers for Cloudflare. */
function shell(): Plugin {
  const colors = backgrounds();
  const manifest = JSON.stringify({
    id: '/', name: BRAND.name, short_name: BRAND.name, description: BRAND.description, lang: 'es', start_url: '/', scope: '/', display: 'standalone',
    background_color: colors.light, theme_color: colors.light,
    icons: [
      { src: '/icon-192.png', sizes: '192x192', type: 'image/png' },
      { src: '/icon-512.png', sizes: '512x512', type: 'image/png' },
      { src: '/icon-maskable-512.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' },
    ],
  });
  return {
    name: 'shell',
    transformIndexHtml: () => [
      { tag: 'title', children: BRAND.name, injectTo: 'head-prepend' as const },
      { tag: 'meta', attrs: { name: 'description', content: BRAND.description }, injectTo: 'head' as const },
      ...(['light', 'dark'] as const).map((scheme) => ({ tag: 'meta', attrs: { name: 'theme-color', content: colors[scheme], media: `(prefers-color-scheme: ${scheme})` }, injectTo: 'head' as const })),
    ],
    configureServer(server) {
      server.middlewares.use('/manifest.webmanifest', (_req, res) => void res.setHeader('content-type', 'application/manifest+json').end(manifest));
    },
    generateBundle: {
      order: 'post',
      handler(_options, bundle) {
        const files = [...Object.keys(bundle).filter((f) => !f.endsWith('.map') && f !== 'index.html'), ...readdirSync(new URL('public', import.meta.url)).filter((f) => !f.endsWith('.txt')), 'manifest.webmanifest'];
        const version = createHash('sha256').update(JSON.stringify(files)).update(JSON.stringify(Object.values(bundle).map((f) => ('code' in f ? f.code : String(f.source))))).digest('hex').slice(0, 12);
        const worker = readFileSync(new URL('src/sw.js', import.meta.url), 'utf8').replace('__VERSION__', version).replace("['__FILES__']", JSON.stringify(['/', ...files.map((f) => `/${f}`)]));
        this.emitFile({ type: 'asset', fileName: 'manifest.webmanifest', source: manifest });
        this.emitFile({ type: 'asset', fileName: 'sw.js', source: worker });
        const lines = Object.entries(HEADERS).map(([name, value]) => `  ${name}: ${value}`).join('\n');
        this.emitFile({ type: 'asset', fileName: '_headers', source: `/*\n${lines}\n/assets/*\n  Cache-Control: public, max-age=31536000, immutable\n/sw.js\n  Cache-Control: no-cache\n` });
      },
    },
  };
}

const port = Number(process.env.WEB_PORT ?? 5173);
/** The server takes no requests from another origin, so this one forwards them. */
const proxy = { '/v1': { target: process.env.API_URL ?? 'http://127.0.0.1:8797', ws: true } };

export default defineConfig({
  plugins: [react(), shell()],
  server: { port, strictPort: true, host: 'localhost', proxy },
  preview: { port, strictPort: true, host: 'localhost', proxy, headers: HEADERS },
  build: { target: ['chrome123', 'safari17.5', 'firefox121'], modulePreload: { polyfill: false }, assetsInlineLimit: 0 },
});
