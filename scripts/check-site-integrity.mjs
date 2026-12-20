#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const rootDir = path.resolve(__dirname, '..');
const publicDir = path.join(rootDir, 'site', 'public');
const PAGES_ORIGIN = 'https://tapwing.pages.dev';

const HTML_ROUTES = [
  { file: 'index.html', canonical: `${PAGES_ORIGIN}/`, checkHreflang: true },
  { file: 'en/index.html', canonical: `${PAGES_ORIGIN}/en/`, checkHreflang: true },
  { file: 'gboard-alternative.html', canonical: `${PAGES_ORIGIN}/gboard-alternative`, checkHreflang: false },
  { file: 'offline-diktat.html', canonical: `${PAGES_ORIGIN}/offline-diktat`, checkHreflang: false },
  { file: 'privacy.html', canonical: `${PAGES_ORIGIN}/privacy`, checkHreflang: false },
  { file: 'kontakt.html', canonical: `${PAGES_ORIGIN}/kontakt`, checkHreflang: false },
  { file: 'impressum.html', canonical: `${PAGES_ORIGIN}/impressum`, checkHreflang: false },
];

const BANNED_SUBSTRINGS = [
  'workers.dev',
  '0,41 ms',
  '0.41 ms',
  '0,41-ms',
  '81,2 %',
  '81.2%',
  '81.2 %',
  'Rambler',
  'Live-Kamera',
  'live camera',
  'Apple Modus',
  'Apple Glas',
  'Liquid Glass',
  'Pixel Slate',
  'PixelBoard',
  'werkzeuge.jpg',
  'themen.jpg',
  'og-tapwing-expressive.jpg',
  '0,25 s',
  'CameraX',
];

function checkFileExistsForUrl(ref, sourceFile) {
  if (!ref.startsWith('/')) return;
  const clean = ref.split('#')[0].split('?')[0];
  if (!clean || clean === '/') return;
  const rel = clean.slice(1);
  const candidates = [
    path.join(publicDir, rel),
    path.join(publicDir, `${rel}.html`),
    path.join(publicDir, rel, 'index.html'),
  ];
  const exists = candidates.some((c) => fs.existsSync(c) && fs.statSync(c).isFile());
  assert.ok(exists, `Broken local link/asset '${ref}' referenced in ${sourceFile}`);
}

for (const page of HTML_ROUTES) {
  const fullPath = path.join(publicDir, page.file);
  assert.ok(fs.existsSync(fullPath), `Missing HTML page: ${page.file}`);
  const html = fs.readFileSync(fullPath, 'utf8');

  assert.match(html, /<title>[^<]+<\/title>/, `${page.file}: missing <title>`);
  assert.match(html, /<meta\s+name="description"\s+content="[^"]+"\s*\/>/, `${page.file}: missing meta description`);
  assert.match(html, /<meta\s+name="robots"\s+content="index,\s*follow/, `${page.file}: missing indexable robots meta`);
  assert.ok(
    html.includes(`<link rel="canonical" href="${page.canonical}" />`),
    `${page.file}: expected canonical ${page.canonical}`
  );

  // Ensure no inline executable scripts (CSP script-src 'self' compliance)
  const scriptTags = [...html.matchAll(/<script\b([^>]*)>([\s\S]*?)<\/script>/gi)];
  for (const [, attrs, body] of scriptTags) {
    const isJsonLd = /type="application\/ld\+json"/i.test(attrs);
    const hasSrc = /\bsrc="[^"]+"/i.test(attrs);
    assert.ok(isJsonLd || hasSrc, `${page.file}: inline executable <script> violates CSP`);
    if (isJsonLd) {
      assert.doesNotThrow(() => JSON.parse(body), `${page.file}: invalid JSON-LD`);
    }
  }

  if (page.checkHreflang) {
    assert.ok(
      html.includes(`<link rel="alternate" hreflang="de" href="${PAGES_ORIGIN}/" />`),
      `${page.file}: missing hreflang="de"`
    );
    assert.ok(
      html.includes(`<link rel="alternate" hreflang="en" href="${PAGES_ORIGIN}/en/" />`),
      `${page.file}: missing hreflang="en"`
    );
    assert.ok(
      html.includes(`<link rel="alternate" hreflang="x-default" href="${PAGES_ORIGIN}/" />`),
      `${page.file}: missing hreflang="x-default"`
    );
  }

  for (const banned of BANNED_SUBSTRINGS) {
    assert.equal(
      html.toLowerCase().includes(banned.toLowerCase()),
      false,
      `${page.file}: contains banned stale/trademark string '${banned}'`
    );
  }

  for (const match of html.matchAll(/(?:src|href|srcset)="(\/[^"]*)"/g)) {
    const raw = match[1].split(',')[0].trim().split(/\s+/)[0];
    checkFileExistsForUrl(raw, page.file);
  }
}

// Verify non-HTML static files
const staticFilesToScan = [
  'robots.txt',
  'sitemap.xml',
  'llms.txt',
  'llms-full.txt',
  'site.webmanifest',
  'js/site-config.js',
  'js/demo-engine.js',
  'js/i18n.js',
  'js/app.js',
];

for (const rel of staticFilesToScan) {
  const fullPath = path.join(publicDir, rel);
  assert.ok(fs.existsSync(fullPath), `Missing static file: ${rel}`);
  const content = fs.readFileSync(fullPath, 'utf8');
  for (const banned of BANNED_SUBSTRINGS) {
    assert.equal(
      content.toLowerCase().includes(banned.toLowerCase()),
      false,
      `${rel}: contains banned stale/trademark string '${banned}'`
    );
  }
}

// Verify _headers retains all security policies
const headers = fs.readFileSync(path.join(publicDir, '_headers'), 'utf8');
for (const required of [
  'X-Content-Type-Options: nosniff',
  'Referrer-Policy: strict-origin-when-cross-origin',
  'X-Frame-Options: SAMEORIGIN',
  'Permissions-Policy: camera=(), microphone=(), geolocation=()',
  'Strict-Transport-Security:',
  "Content-Security-Policy: default-src 'self'",
]) {
  assert.ok(headers.includes(required), `_headers missing required security header: ${required}`);
}

// Verify robots.txt keeps all crawler permissions intact and uses tapwing.pages.dev
const robots = fs.readFileSync(path.join(publicDir, 'robots.txt'), 'utf8');
for (const agent of ['Googlebot', 'Google-Extended', 'Bingbot', 'BraveBot', 'OAI-SearchBot', 'GPTBot', 'ClaudeBot', 'PerplexityBot', 'Applebot-Extended']) {
  assert.ok(robots.includes(`User-agent: ${agent}`), `robots.txt missing ${agent}`);
}
assert.ok(robots.includes(`Sitemap: ${PAGES_ORIGIN}/sitemap.xml`), 'robots.txt missing tapwing.pages.dev sitemap');

console.log(`OK: Verified ${HTML_ROUTES.length} HTML routes, ${staticFilesToScan.length} static assets, CSP, headers, hreflang, and factual guardrails.`);
