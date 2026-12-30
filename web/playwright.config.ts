import { defineConfig } from '@playwright/test';

/** Own ports, away from those of `npm run dev`, which somebody else may be using. */
export const PORTS = { web: 5391, server: 8891, fcm: 8892 };
export const ORIGIN = `http://localhost:${PORTS.web}`;

export default defineConfig({
  testDir: 'e2e',
  outputDir: '../node_modules/.cache/web-test-results',
  // One browser at a time: this computer has little memory and is shared.
  workers: 1,
  fullyParallel: false,
  timeout: 30_000,
  expect: { timeout: 7000 },
  reporter: [['list']],
  // The installed Chrome: nothing to download.
  use: { channel: 'chrome', baseURL: ORIGIN, locale: 'es-PE', timezoneId: 'America/Lima', serviceWorkers: 'block', contextOptions: { reducedMotion: 'reduce' }, viewport: { width: 1200, height: 800 }, trace: 'off' },
  webServer: {
    command: 'npx vite preview', url: ORIGIN, reuseExistingServer: false, stdout: 'ignore', stderr: 'ignore',
    env: { WEB_PORT: String(PORTS.web), API_URL: `http://127.0.0.1:${PORTS.server}` },
  },
});
