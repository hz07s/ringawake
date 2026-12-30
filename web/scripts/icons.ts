/** Draws the icons of the app from the color of theme.css. Only needed again if the color or the drawing change: `node scripts/icons.ts`. */
import { readFileSync, writeFileSync } from 'node:fs';
import { chromium } from '@playwright/test';

const accent = /--accent:\s*light-dark\((#\w+)/.exec(readFileSync(new URL('../src/theme.css', import.meta.url), 'utf8'))![1]!;
const clock = '<circle cx="12" cy="13" r="8"/><path d="M12 9v4l2 2"/><path d="M5 3 2 6"/><path d="m22 6-3-3"/><path d="M6.38 18.7 4 21"/><path d="M17.64 18.67 20 21"/>';
/** `scale`: part of the square that the drawing takes. */
const svg = (radius: number, scale: number) => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512"><rect width="512" height="512" rx="${radius}" fill="${accent}"/><g transform="translate(${256 - 256 * scale} ${256 - 256 * scale}) scale(${(512 / 24) * scale})" fill="none" stroke="#fff" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">${clock}</g></svg>`;
const out = (name: string) => new URL(`../public/${name}`, import.meta.url);

writeFileSync(out('icon.svg'), svg(128, 0.62));
const browser = await chromium.launch({ channel: 'chrome' });
const page = await browser.newPage();
for (const [name, size, radius, scale] of [['icon-192.png', 192, 112, 0.6], ['icon-512.png', 512, 112, 0.6], ['icon-maskable-512.png', 512, 0, 0.48], ['icon-180.png', 180, 0, 0.58]] as const) {
  await page.setViewportSize({ width: size, height: size });
  await page.setContent(`<style>body{margin:0}svg{display:block;width:100vw}</style>${svg(radius, scale)}`);
  writeFileSync(out(name), await page.screenshot({ omitBackground: true }));
}
await browser.close();
