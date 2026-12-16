#!/usr/bin/env node
// Bakes the initial decoration results into each tool page's HTML so the first
// paint already shows them (no prompt, no layout shift). ui.js binds the
// pre-rendered cards instead of re-rendering them.
// Run after changing the engine, page copy, or default sample word.
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';

const ROOT = path.resolve(import.meta.dirname, '..');
const ENGINE = path.join(ROOT, 'html/js/zakhrafa-engine.js');

vm.runInThisContext(fs.readFileSync(ENGINE, 'utf8'));
const Z = globalThis.Zakhrafa;

const esc = (s) => String(s)
  .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

const PLATFORMS = ['pubg', 'freefire', 'tiktok', 'instagram', 'facebook'];
const PLATFORM_LABELS = { pubg: 'ببجي', freefire: 'فري فاير', tiktok: 'تيك توك', instagram: 'انستقرام', facebook: 'فيسبوك' };

function cardHtml(res) {
  const ar = /[\u0600-\u06FF]/.test(res.text);
  return '<article class="r-card" data-cat="' + esc(res.category || '') + '" data-i="' + (res.i || 0) + '">' +
    '<div class="r-head"><span class="r-label">' + esc(res.style) + '</span>' +
    '<div class="r-actions">' +
    '<button type="button" class="fav-icon edit-icon" aria-label="تعديل هذه الزخرفة">✎</button>' +
    '<button type="button" class="fav-icon" aria-label="إضافة للمفضلة">♥</button>' +
    '</div></div>' +
    '<div class="r-text' + (ar ? ' ar' : '') + '">' + esc(res.text) + '</div>' +
    '<div class="r-foot"><button type="button" class="btn-copy">نسخ</button>' +
    '<button type="button" class="share-img-btn" aria-label="مشاركة كصورة">🖼️ مشاركة كصورة</button></div></article>';
}

function filterBarHtml(currentFilter, config) {
  const cats = [
    { id: 'all', label: 'الكل' },
    { id: 'new', label: '✨ جديد' },
    { id: 'arabic', label: 'عربي' },
    { id: 'english', label: 'انجليزي' },
    { id: 'rare-ar', label: 'نادر عربي' },
    { id: 'rare-en', label: 'نادر إنجليزي' }
  ];
  for (const p of PLATFORMS) {
    if (config.filter === p || config.platform === p) cats.push({ id: p, label: PLATFORM_LABELS[p] });
  }
  return '<div class="filter-row">' + cats.map(c =>
    '<button type="button" class="btn-filter' + (c.id === currentFilter ? ' active' : '') + '" data-f="' + c.id + '">' + c.label + '</button>'
  ).join('') + '</div>';
}


// Replaces the whole <div id="results"> ... </div> block (balanced divs).
function replaceResultsBlock(html, inner) {
  const marker = '<div id="results">';
  const start = html.indexOf(marker);
  if (start < 0) return null;
  let i = start + marker.length;
  let depth = 1;
  while (i < html.length && depth > 0) {
    const open = html.indexOf('<div', i);
    const close = html.indexOf('</div>', i);
    if (close < 0) return null;
    if (open >= 0 && open < close) { depth++; i = open + 4; }
    else { depth--; i = close + 6; }
  }
  if (depth !== 0) return null;
  return html.slice(0, start) + marker + inner + '</div>' + html.slice(i);
}

const pages = [];
for (const dir of ['.', 'arabic', 'english', 'pubg', 'freefire', 'tiktok', 'instagram', 'facebook']) {
  pages.push(path.join(ROOT, 'html', dir, 'index.html'));
}

let done = 0;
for (const file of pages) {
  if (!fs.existsSync(file)) continue;
  let html = fs.readFileSync(file, 'utf8');
  if (!html.includes('<div id="results">')) { console.log('skip (no results slot):', path.relative(ROOT, file)); continue; }

  const sample = (html.match(/id="inp"[^>]*value="([^"]*)"/) || [])[1];
  const initArg = (html.match(/ZakhrafaUI\.init\((\{[^)]*\})\)/) || [])[1] || '{}';
  if (/tab\s*:\s*'symbols'/.test(initArg)) { console.log('skip (symbols tab):', path.relative(ROOT, file)); continue; }
  if (sample === undefined) { console.log('skip (no sample):', path.relative(ROOT, file)); continue; }

  const config = { filter: 'all', platform: 'none', ...vm.runInNewContext('(' + initArg + ')') };
  let currentFilter = 'all';
  if (config.filter && config.filter !== 'all') currentFilter = config.filter;
  if (config.platform && config.platform !== 'none') currentFilter = config.platform;

  // Bake EVERY result into the HTML. These decorations are the page's main
  // content: search engines don't scroll, so anything loaded on scroll is
  // invisible to them (cutting this to 8 cards in Dec 2026 tanked rankings).
  // Off-screen cards cost little thanks to content-visibility in style.css.
  const results = Z.generateAll(sample, currentFilter, config.platform || 'none');
  const inner = '<!--pre-->' + filterBarHtml(currentFilter, config) +
    '<div class="results" id="decorate-list">' + results.map(cardHtml).join('') + '</div><!--/pre-->';
  html = replaceResultsBlock(html, inner) || html;
  fs.writeFileSync(file, html);
  console.log('prerendered', path.relative(ROOT, file), '-', results.length, 'results');
  done++;
}
console.log('done:', done, 'pages');
