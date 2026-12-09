#!/usr/bin/env node
// Build step: bake initial results, inline the CSS (kills the render-blocking
// request), and content-hash the JS URLs so they can be cached forever.
// Run before deploying: node scripts/build.mjs
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { execFileSync } from 'node:child_process';

const ROOT = path.resolve(import.meta.dirname, '..');

// 1) bake the initial results into the pages
execFileSync(process.execPath, [path.join(ROOT, 'scripts/prerender.mjs')], { stdio: 'inherit' });

const css = fs.readFileSync(path.join(ROOT, 'html/css/style.css'), 'utf8');
if (css.includes('</style')) throw new Error('CSS contains </style> — cannot inline safely');

const jsFiles = ['zakhrafa-engine.js', 'ui.js', 'ads.js', 'site.js'];
const hashes = {};
for (const f of jsFiles) {
  const buf = fs.readFileSync(path.join(ROOT, 'html/js', f));
  hashes[f] = crypto.createHash('sha256').update(buf).digest('hex').slice(0, 10);
}

function htmlFiles(dir) {
  const out = [];
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) out.push(...htmlFiles(p));
    else if (e.name.endsWith('.html')) out.push(p);
  }
  return out;
}

let changed = 0;
for (const file of htmlFiles(path.join(ROOT, 'html'))) {
  let h = fs.readFileSync(file, 'utf8');
  const before = h;

  // inline CSS (replace the <link> once, then keep the <style> block fresh)
  const styleBlock = '<style id="site-css">\n' + css + '\n</style>';
  if (h.includes('<style id="site-css">')) {
    h = h.replace(/<style id="site-css">[\s\S]*?<\/style>/, styleBlock);
  } else {
    h = h.replace(/<link rel="stylesheet" href="\/css\/style\.css[^"]*">/, styleBlock);
  }

  // version JS URLs
  for (const f of jsFiles) {
    const re = new RegExp('src="/js/' + f.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '(?:\\?v=[^"]*)?"');
    h = h.replace(re, 'src="/js/' + f + '?v=' + hashes[f] + '"');
  }

  // LCP hint for the logo
  h = h.replace(/(<img src="\/logo\.png")(?![^>]*fetchpriority)/, '$1 fetchpriority="high"');

  // site.js (footer share + PWA) on every page
  if (h.includes('/js/site.js')) {
    h = h.replace(/src="\/js\/site\.js(?:\?v=[^"]*)?"/, 'src="/js/site.js?v=' + hashes['site.js'] + '"');
  } else {
    h = h.replace('</body>', '<script src="/js/site.js?v=' + hashes['site.js'] + '" defer></script>\n</body>');
  }

  if (h !== before) {
    fs.writeFileSync(file, h);
    changed++;
  }
}
console.log('built', changed, 'pages | js hashes', hashes);
