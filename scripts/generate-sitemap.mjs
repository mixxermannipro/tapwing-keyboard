#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const rootDir = path.resolve(__dirname, '..');
const publicDir = path.join(rootDir, 'site', 'public');
const sitemapPath = path.join(publicDir, 'sitemap.xml');
const baseUrl = 'https://tapwing.pages.dev';

const ROUTE_META = {
  'index.html': { route: '/', changefreq: 'weekly', priority: '1.0', hreflang: true },
  'en/index.html': { route: '/en/', changefreq: 'weekly', priority: '1.0', hreflang: true },
  'gboard-alternative.html': { route: '/gboard-alternative', changefreq: 'monthly', priority: '0.9', hreflang: false },
  'offline-diktat.html': { route: '/offline-diktat', changefreq: 'monthly', priority: '0.9', hreflang: false },
  'privacy.html': { route: '/privacy', changefreq: 'yearly', priority: '0.8', hreflang: false },
  'kontakt.html': { route: '/kontakt', changefreq: 'yearly', priority: '0.6', hreflang: false },
  'impressum.html': { route: '/impressum', changefreq: 'yearly', priority: '0.4', hreflang: false },
};

const EXTRA_DOCS = [
  { route: '/llms.txt', changefreq: 'monthly', priority: '0.7' },
  { route: '/llms-full.txt', changefreq: 'monthly', priority: '0.7' },
];

function collectHtmlFiles(dir, prefix = '') {
  const collected = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const rel = prefix ? `${prefix}/${entry.name}` : entry.name;
    if (entry.isDirectory()) {
      collected.push(...collectHtmlFiles(path.join(dir, entry.name), rel));
    } else if (entry.isFile() && entry.name.endsWith('.html')) {
      collected.push(rel);
    }
  }
  return collected;
}

const htmlFiles = collectHtmlFiles(publicDir).sort((a, b) => {
  const pa = Number(ROUTE_META[a]?.priority ?? '0.5');
  const pb = Number(ROUTE_META[b]?.priority ?? '0.5');
  if (pb !== pa) return pb - pa;
  return a.localeCompare(b);
});

const entries = [];
for (const file of htmlFiles) {
  const meta = ROUTE_META[file] ?? {
    route: '/' + file.replace(/\.html$/, ''),
    changefreq: 'monthly',
    priority: '0.7',
    hreflang: false,
  };
  const lines = [
    '  <url>',
    `    <loc>${baseUrl}${meta.route}</loc>`,
    `    <changefreq>${meta.changefreq}</changefreq>`,
    `    <priority>${meta.priority}</priority>`,
  ];
  if (meta.hreflang) {
    lines.push(
      `    <xhtml:link rel="alternate" hreflang="de" href="${baseUrl}/" />`,
      `    <xhtml:link rel="alternate" hreflang="en" href="${baseUrl}/en/" />`,
      `    <xhtml:link rel="alternate" hreflang="x-default" href="${baseUrl}/" />`,
    );
  }
  lines.push('  </url>');
  entries.push(lines.join('\n'));
}

for (const doc of EXTRA_DOCS) {
  const localPath = path.join(publicDir, doc.route.slice(1));
  if (!fs.existsSync(localPath)) continue;
  entries.push(
    [
      '  <url>',
      `    <loc>${baseUrl}${doc.route}</loc>`,
      `    <changefreq>${doc.changefreq}</changefreq>`,
      `    <priority>${doc.priority}</priority>`,
      '  </url>',
    ].join('\n'),
  );
}

const xml = [
  '<?xml version="1.0" encoding="UTF-8"?>',
  '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"',
  '        xmlns:xhtml="http://www.w3.org/1999/xhtml">',
  ...entries,
  '</urlset>',
  '',
].join('\n');

const checkOnly = process.argv.includes('--check');
if (checkOnly) {
  const current = fs.existsSync(sitemapPath) ? fs.readFileSync(sitemapPath, 'utf8') : '';
  if (current !== xml) {
    console.error('ERROR: site/public/sitemap.xml is out of sync. Run: node scripts/generate-sitemap.mjs');
    process.exit(1);
  }
  console.log(`OK: sitemap.xml matches ${htmlFiles.length} HTML routes + docs.`);
} else {
  fs.writeFileSync(sitemapPath, xml, 'utf8');
  console.log(`Generated site/public/sitemap.xml with ${entries.length} entries.`);
}
