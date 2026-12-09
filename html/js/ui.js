/**
 * Zakhrafa UI Helper v8
 */
(function() {
    const Z = window.Zakhrafa;
    if (!Z) return;

    let currentTab = 'decorate';
    let firstDecorate = true;
    let currentFilter = 'all';

    const platformLabels = {
        pubg: 'ببجي',
        freefire: 'فري فاير',
        tiktok: 'تيك توك',
        instagram: 'انستقرام',
        facebook: 'فيسبوك'
    };

    function make(tag, className, text) {
        const el = document.createElement(tag);
        if (className) el.className = className;
        if (text !== undefined) el.textContent = text;
        return el;
    }

    const UI = {
        init: function(options) {
            this.config = Object.assign({
                inputId: 'inp',
                resultsId: 'results',
                statusId: 'sc',
                filter: 'all',
                platform: 'none',
                emptyIcon: '✦',
                emptyText: 'اكتب اسمك وبتظهر النتائج هنا'
            }, options || {});

            this.input = document.getElementById(this.config.inputId);
            this.container = document.getElementById(this.config.resultsId);
            this.status = document.getElementById(this.config.statusId);
            if (!this.input || !this.container) return;

            // Tapping the sample text ("زخرفة", "Hello", "ببجي", ...) selects it,
            // so one tap then Delete — or just typing — replaces it, instead of
            // dropping a cursor inside the word.
            this.sampleValues = ['زخرفة', 'Hello', this.input.value.trim()];
            const selectSample = () => {
                if (this.sampleValues.indexOf(this.input.value.trim()) !== -1) {
                    // Deferred: the browser applies its tap-to-position caret
                    // after the click handler, which would undo select().
                    setTimeout(() => { try { this.input.select(); } catch (e) {} }, 0);
                }
            };
            this.input.addEventListener('focus', selectSample);
            this.input.addEventListener('click', selectSample);

            // Remember where the caret is, so symbols insert at that spot even
            // after the button steals focus.
            this._caret = null;
            const trackCaret = () => {
                try {
                    if (typeof this.input.selectionStart === 'number') this._caret = this.input.selectionStart;
                } catch (e) {}
            };
            ['keyup', 'mouseup', 'click', 'select', 'input', 'focus'].forEach(ev =>
                this.input.addEventListener(ev, trackCaret));

            // Compact sticky input: when it pins under the menu, add .stuck so
            // the field shrinks and results get more room.
            const inputWrap = this.input.parentNode;
            if (inputWrap && inputWrap.classList) {
                let raf = 0;
                const syncStuck = () => {
                    raf = 0;
                    const limit = window.matchMedia('(max-width: 640px)').matches ? 41 : 45;
                    inputWrap.classList.toggle('stuck', inputWrap.getBoundingClientRect().top <= limit + 1);
                };
                const onScroll = () => { if (!raf) raf = requestAnimationFrame(syncStuck); };
                window.addEventListener('scroll', onScroll, { passive: true });
                window.addEventListener('resize', onScroll, { passive: true });
                syncStuck();
            }

            currentFilter = 'all';
            if (this.config.filter !== 'all') currentFilter = this.config.filter;
            if (this.config.platform !== 'none') currentFilter = this.config.platform;

            const path = window.location.pathname;
            document.querySelectorAll('.top-nav a').forEach(a => {
                const href = a.getAttribute('href');
                const active = href === path || (path === '/' && href === '/') || (path.endsWith('/') && href === path);
                a.classList.toggle('active', active);
                if (active) a.setAttribute('aria-current', 'page');
            });

            if (this.status) this.status.textContent = Z.countStyles() + '+ نمط';
            document.querySelectorAll('.nav-item').forEach(btn => {
                if (!btn.dataset.tab) return; // e.g. the share button
                btn.addEventListener('click', () => this.switchTab(btn.dataset.tab, btn));
            });

            // Prefetch top-nav pages on hover/touch so navigation feels instant.
            document.querySelectorAll('.top-nav a[href]').forEach(a => {
                const url = a.href;
                if (!url || url === location.href) return;
                const prefetch = () => {
                    if (document.querySelector('link[rel="prefetch"][href="' + url + '"]')) return;
                    const l = document.createElement('link');
                    l.rel = 'prefetch';
                    l.as = 'document';
                    l.href = url;
                    document.head.appendChild(l);
                };
                a.addEventListener('mouseenter', prefetch, { once: true });
                a.addEventListener('touchstart', prefetch, { once: true, passive: true });
            });

            const startTab = this.config.tab || 'decorate';
            this.switchTab(startTab, document.querySelector(".nav-item[data-tab='" + startTab + "']"));
            this.showResumePill();
            this.updateFavBadge();
        },

        switchTab: function(tab, btn) {
            currentTab = tab;
            document.querySelectorAll('.nav-item').forEach(x => x.classList.remove('active'));
            if (btn) btn.classList.add('active');
            if (this._rest) { clearTimeout(this._rest); this._rest = null; }
            this.cancelLazyAppend();
            // On the very first paint keep the server-rendered results markup.
            const keepPre = firstDecorate && tab === 'decorate' && !!this.container.querySelector('.r-card');
            if (!keepPre) this.container.innerHTML = '';
            if (tab === 'decorate') this.setupDecorate();
            else if (tab === 'symbols') this.renderSymbols();
            else if (tab === 'fav') this.renderFavorites();
            // The panel is rebuilt below the fold — bring the user back up to it
            // instead of leaving them stranded mid-page.
            if (window.scrollY > 0) {
                try { window.scrollTo({ top: 0, behavior: 'smooth' }); }
                catch (e) { window.scrollTo(0, 0); }
            }
        },

        setupDecorate: function() {
            const filterBar = make('div', 'filter-row');
            const cats = [
                {id: 'all', label: 'الكل'},
                {id: 'new', label: '✨ جديد'},
                {id: 'arabic', label: 'عربي'},
                {id: 'english', label: 'انجليزي'},
                {id: 'rare-ar', label: 'نادر عربي'},
                {id: 'rare-en', label: 'نادر إنجليزي'}
            ];
            Object.keys(platformLabels).forEach(p => {
                if (this.config.filter === p || this.config.platform === p) cats.push({id: p, label: platformLabels[p]});
            });

            cats.forEach(cat => {
                const btn = make('button', 'btn-filter' + (currentFilter === cat.id ? ' active' : ''), cat.label);
                btn.type = 'button';
                btn.dataset.f = cat.id;
                btn.addEventListener('click', () => {
                    currentFilter = cat.id;
                    const wantsEnglish = currentFilter === 'english' || currentFilter === 'rare-en';
                    const wantsArabic = currentFilter === 'arabic' || currentFilter === 'rare-ar';
                    if (wantsEnglish && (this.input.value === 'زخرفة' || !/[a-zA-Z]/.test(this.input.value))) this.input.value = 'Hello';
                    else if (wantsArabic && (this.input.value === 'Hello' || /[a-zA-Z]/.test(this.input.value))) this.input.value = 'زخرفة';
                    filterBar.querySelectorAll('.btn-filter').forEach(x => x.classList.remove('active'));
                    btn.classList.add('active');
                    this.generate();
                });
                filterBar.appendChild(btn);
            });
            const oldBar = this.container.querySelector('.filter-row');
            if (oldBar) oldBar.remove();

            let list = this.container.querySelector('.results');
            if (!list) list = make('div', 'results');
            list.id = 'decorate-list';
            if (list.parentNode === this.container) {
                // Keep the filter bar above the (pre-rendered) list.
                this.container.insertBefore(filterBar, list);
            } else {
                this.container.appendChild(filterBar);
                this.container.appendChild(list);
            }

            this.generate = () => {
                this.cancelLazyAppend();
                const resume = document.getElementById('z-resume');
                if (resume) resume.remove();
                const text = this.input.value.trim();
                try { if (text) localStorage.setItem('z_name', text); } catch (e) {}
                list.innerHTML = '';
                if (!text) {
                    list.appendChild(this.emptyState(this.config.emptyIcon, this.config.emptyText));
                    return;
                }

                let results;
                if (currentFilter === 'new') {
                    // Weekly rotating selection from the full set — fresh content
                    // without new URLs (so nothing changes for SEO).
                    const all = Z.generateAll(text, 'all', this.config.platform);
                    const take = 24;
                    const week = Math.floor(Date.now() / 604800000);
                    const start = all.length > take ? (week * 37) % (all.length - take) : 0;
                    results = all.slice(start, start + take);
                } else {
                    results = Z.generateAll(text, currentFilter, this.config.platform);
                }
                if (!results.length) {
                    list.appendChild(this.emptyState('∅', 'مافيه نتايج'));
                    return;
                }

                // First screenful paints immediately; the rest stream in so LCP
                // isn't blocked behind ~190 cards of DOM work.
                const FIRST = 16, CHUNK = 24;
                let i = 0;
                const frag = document.createDocumentFragment();
                for (; i < Math.min(FIRST, results.length); i++) frag.appendChild(this.resultCard(results[i]));
                list.appendChild(frag);
                if (i < results.length) {
                    const more = () => {
                        this._rest = null;
                        if (!list.isConnected) return;
                        const f = document.createDocumentFragment();
                        for (let n = 0; n < CHUNK && i < results.length; n++, i++) f.appendChild(this.resultCard(results[i]));
                        list.appendChild(f);
                        if (i < results.length) this._rest = setTimeout(more, 50);
                    };
                    this._rest = setTimeout(more, 50);
                }
            };

            this.input.oninput = () => {
                if (currentTab !== 'decorate') return;
                clearTimeout(this._t);
                this._t = setTimeout(this.generate, 90);
            };
            if (firstDecorate && list.querySelector('.r-card')) {
                const preCount = list.querySelectorAll('.r-card').length;
                // Results are pre-rendered in the HTML: bind them instead of
                // re-rendering, so the first paint already shows everything.
                Array.prototype.forEach.call(list.querySelectorAll('.r-card'), (card) => {
                    const cat = card.getAttribute('data-cat') || 'arabic';
                    const idx = parseInt(card.getAttribute('data-i') || '0', 10);
                    const textEl = card.querySelector('.r-text');
                    const labelEl = card.querySelector('.r-label');
                    this.bindCard(card, {
                        text: textEl ? textEl.textContent : '',
                        style: labelEl ? labelEl.textContent : '',
                        category: cat,
                        i: idx,
                        map: (Z.mapFor ? Z.mapFor(cat, idx) : null)
                    });
                });
                this.armLazyAppend(list, preCount);
            } else {
                this.generate();
            }
            firstDecorate = false;
        },

        resultCard: function(res) {
            const card = make('article', 'r-card');
            card.setAttribute('data-cat', res.category || '');
            card.setAttribute('data-i', String(res.i || 0));
            const head = make('div', 'r-head');
            const label = make('span', 'r-label', res.style);
            const actions = make('div', 'r-actions');
            const edit = make('button', 'fav-icon edit-icon', '✎');
            edit.type = 'button';
            edit.setAttribute('aria-label', 'تعديل هذه الزخرفة');
            const fav = make('button', 'fav-icon' + (this.isFavorite(res.text) ? ' active' : ''), '♥');
            fav.type = 'button';
            fav.setAttribute('aria-label', 'إضافة للمفضلة');
            actions.append(edit, fav);
            head.append(label, actions);

            const isArabic = /[\u0600-\u06FF]/.test(res.text);
            const text = make('div', 'r-text' + (isArabic ? ' ar' : ''), res.text);
            const copy = make('button', 'btn-copy', 'نسخ');
            copy.type = 'button';
            const shareImg = make('button', 'share-img-btn', '🖼️ مشاركة كصورة');
            shareImg.type = 'button';
            shareImg.setAttribute('aria-label', 'مشاركة كصورة');
            const foot = make('div', 'r-foot');
            foot.append(copy, shareImg);

            card.append(head, text, foot);
            this.bindCard(card, res);
            return card;
        },

        // The rest of the pre-rendered list streams in once the user scrolls
        // near its end (user-initiated, so it doesn't count as layout shift).
        armLazyAppend: function(list, start) {
            if (!start) return;
            const onScroll = () => {
                if (!list.isConnected) { this.cancelLazyAppend(); return; }
                const rect = list.getBoundingClientRect();
                if (rect.bottom - window.innerHeight < 800) {
                    this.cancelLazyAppend();
                    this.appendRest(list, start);
                }
            };
            window.addEventListener('scroll', onScroll, { passive: true });
            window.addEventListener('resize', onScroll, { passive: true });
            this._lazy = { onScroll: onScroll };
        },

        cancelLazyAppend: function() {
            if (!this._lazy) return;
            window.removeEventListener('scroll', this._lazy.onScroll);
            window.removeEventListener('resize', this._lazy.onScroll);
            this._lazy = null;
        },

        appendRest: function(list, start) {
            const text = this.input.value.trim();
            if (!text) return;
            const results = Z.generateAll(text, currentFilter, this.config.platform);
            let i = start;
            const more = () => {
                this._rest = null;
                if (!list.isConnected) return;
                const f = document.createDocumentFragment();
                for (let n = 0; n < 40 && i < results.length; n++, i++) f.appendChild(this.resultCard(results[i]));
                list.appendChild(f);
                if (i < results.length) this._rest = setTimeout(more, 30);
            };
            more();
        },

        // Wires a card (fresh or pre-rendered) to copy / edit / favorite.
        bindCard: function(card, res) {
            const textEl = card.querySelector('.r-text');
            const copy = card.querySelector('.btn-copy');
            const edit = card.querySelector('.edit-icon');
            const shareImg = card.querySelector('.share-img-btn');
            if (shareImg) shareImg.addEventListener('click', () => this.shareImage(res.text));
            const fav = card.querySelector('.r-actions .fav-icon:not(.edit-icon)');
            if (copy) copy.addEventListener('click', () => this.copy(res.text, copy));
            if (edit) edit.addEventListener('click', () => this.editResult(res.text, res));
            if (textEl) {
                textEl.title = 'اضغط للتعديل';
                textEl.style.cursor = 'pointer';
                textEl.addEventListener('click', () => this.editResult(res.text, res));
            }
            if (fav) {
                if (this.isFavorite(res.text)) fav.classList.add('active');
                fav.addEventListener('click', () => this.toggleFav(res.text, fav));
            }
        },

        // Edit one decoration without touching the base word or the other cards.
        editResult: function(value, res) {
            if (document.getElementById('z-edit-overlay')) return;
            const overlay = make('div', 'edit-overlay');
            overlay.id = 'z-edit-overlay';
            const card = make('div', 'edit-card');
            const title = make('div', 'edit-title', 'عدّل الزخرفة كما تريد ثم انسخها');
            const field = document.createElement('textarea');
            field.className = 'edit-input';
            field.value = value;
            field.dir = 'auto';
            field.rows = 2;
            field.spellcheck = false;
            // Typed letters get the same decoration as the result being edited.
            const mapObj = (res && res.map && window.Zakhrafa && Zakhrafa.decodeMap)
                ? Zakhrafa.decodeMap(res.map, res.category === 'english' ? 'en' : 'ar')
                : null;
            let prev = field.value;
            field.addEventListener('input', (ev) => {
                if (ev.isComposing || !mapObj) { prev = field.value; return; }
                const cur = field.value;
                if (cur.length > prev.length) {
                    const start = Math.max(0, field.selectionStart - (cur.length - prev.length));
                    const inserted = cur.slice(start, field.selectionStart);
                    const mapped = applyMap(inserted);
                    if (mapped !== inserted) {
                        field.value = cur.slice(0, start) + mapped + cur.slice(field.selectionStart);
                        const pos = start + mapped.length;
                        try { field.setSelectionRange(pos, pos); } catch (e2) {}
                    }
                }
                prev = field.value;
            });
            const applyMap = (str) => {
                if (!mapObj) return str;
                let out = '';
                for (const ch of str) out += (mapObj[ch] || mapObj[ch.toLowerCase()] || ch);
                return out;
            };
            field.addEventListener('compositionend', () => {
                // IME commits can bypass the per-keystroke mapping — map the whole
                // field (idempotent for characters that are already decorated).
                if (mapObj) {
                    const mapped = applyMap(field.value);
                    if (mapped !== field.value) {
                        field.value = mapped;
                        const end = field.value.length;
                        try { field.setSelectionRange(end, end); } catch (e) {}
                    }
                }
                prev = field.value;
            });
            field.addEventListener('keydown', (e) => {
                // Enter copies instead of inserting a newline.
                if (e.key === 'Enter') { e.preventDefault(); this.copy(field.value, copyBtn); }
            });
            const actions = make('div', 'edit-actions');
            const applyBtn = make('button', 'btn-copy edit-apply', 'تطبيق الزخرفة');
            applyBtn.type = 'button';
            if (!mapObj) applyBtn.style.display = 'none';
            applyBtn.addEventListener('click', () => {
                if (!mapObj) return;
                field.value = applyMap(field.value);
                prev = field.value;
                const end = field.value.length;
                try { field.focus(); field.setSelectionRange(end, end); } catch (e) {}
                applyBtn.textContent = '✓ تم التطبيق';
                setTimeout(() => { applyBtn.textContent = 'تطبيق الزخرفة'; }, 1200);
            });
            const row = make('div', 'edit-actions-row');
            const copyBtn = make('button', 'btn-copy', 'نسخ');
            copyBtn.type = 'button';
            copyBtn.addEventListener('click', () => this.copy(field.value, copyBtn));
            const cancelBtn = make('button', 'btn-filter edit-cancel', 'إلغاء');
            cancelBtn.type = 'button';
            row.append(copyBtn, cancelBtn);
            actions.append(applyBtn, row);
            card.append(title, field, actions);
            overlay.appendChild(card);

            const onKey = (e) => { if (e.key === 'Escape') close(); };
            function close() {
                document.removeEventListener('keydown', onKey);
                document.body.style.overflow = '';
                overlay.remove();
            }
            cancelBtn.addEventListener('click', close);
            overlay.addEventListener('click', (e) => { if (e.target === overlay) close(); });
            document.addEventListener('keydown', onKey);
            document.body.style.overflow = 'hidden';
            document.body.appendChild(overlay);
            // Caret at the end, never select-all: selecting made the first typed
            // letter wipe the whole decoration (looked like it "became normal text").
            setTimeout(() => {
                try {
                    field.focus();
                    const end = field.value.length;
                    field.setSelectionRange(end, end);
                } catch (e) {}
            }, 60);
        },

        emptyState: function(icon, message) {
            const empty = make('div', 'empty');
            empty.append(make('div', 'icon', icon), make('p', '', message));
            return empty;
        },

        renderSymbols: function() {
            const cats = Object.keys(Z.symbolLab || {});
            if (!cats.length) {
                this.container.appendChild(this.emptyState('★', 'مافيه رموز حالياً'));
                return;
            }

            const tabs = make('div', 'sym-tabs');
            const grid = make('div', 'sym-grid');
            grid.id = 'sym-grid';
            cats.forEach((cat, i) => {
                const btn = make('button', 'sym-tab' + (i === 0 ? ' active' : ''), cat);
                btn.type = 'button';
                btn.addEventListener('click', () => this.switchSymCat(cat, btn));
                tabs.appendChild(btn);
            });
            this.container.append(tabs, grid);
            this.switchSymCat(cats[0]);
        },

        switchSymCat: function(cat, btn) {
            if (btn) {
                document.querySelectorAll('.sym-tab').forEach(x => x.classList.remove('active'));
                btn.classList.add('active');
            }
            const grid = document.getElementById('sym-grid');
            if (!grid) return;
            grid.innerHTML = '';
            const all = this.symbolsFor(cat);
            this._symToken = (this._symToken || 0) + 1;
            const token = this._symToken;
            let i = 0;
            // Render in batches so opening رموز never blocks the main thread.
            const more = () => {
                if (token !== this._symToken || !grid.isConnected) return;
                const frag = document.createDocumentFragment();
                for (let n = 0; n < 60 && i < all.length; n++, i++) frag.appendChild(this.symbolItem(all[i]));
                grid.appendChild(frag);
                if (i < all.length) setTimeout(more, 0);
            };
            more();
        },

        symbolsFor: function(cat) {
            this._symCache = this._symCache || {};
            if (!this._symCache[cat]) {
                const seen = new Set();
                this._symCache[cat] = (Z.symbolLab[cat] || [])
                    .map(s => s.replace(/\n/g, ''))
                    .filter(s => s && !seen.has(s) && (seen.add(s), true));
            }
            return this._symCache[cat];
        },

        symbolItem: function(symbol) {
            const item = make('button', 'sym-item', symbol);
            item.type = 'button';
            item.setAttribute('aria-label', 'إضافة الرمز ' + symbol);
            item.addEventListener('click', () => {
                // If the field still holds the sample word, replace it with the
                // symbol; otherwise insert it at the caret (where the user
                // clicked inside the word), falling back to the end.
                const inp = this.input;
                const val = inp.value;
                const isSample = (this.sampleValues || []).indexOf(val.trim()) !== -1;
                let caret;
                if (isSample) {
                    inp.value = symbol;
                    caret = symbol.length;
                } else {
                    let start = (typeof this._caret === 'number' && this._caret >= 0 && this._caret <= val.length)
                        ? this._caret : val.length;
                    let end = start;
                    inp.value = val.slice(0, start) + symbol + val.slice(end);
                    caret = start + symbol.length;
                }
                this._caret = caret;
                item.classList.add('picked');
                setTimeout(() => item.classList.remove('picked'), 180);
                inp.focus();
                try { inp.setSelectionRange(caret, caret); } catch (e) {}
                if (this.generate) this.generate();
            });
            return item;
        },

        renderFavorites: function() {
            const favs = JSON.parse(localStorage.getItem('z_favs') || '[]');
            if (!favs.length) {
                this.container.appendChild(this.emptyState('♡', 'ما عندك مفضلات حالياً'));
                return;
            }
            const list = make('div', 'results');
            favs.forEach(text => list.appendChild(this.resultCard({text: text, style: 'مفضلة', category: 'fav'})));
            this.container.appendChild(list);
        },

        isFavorite: function(text) {
            return JSON.parse(localStorage.getItem('z_favs') || '[]').includes(text);
        },

        toggleFav: function(text, el) {
            let favs = JSON.parse(localStorage.getItem('z_favs') || '[]');
            if (favs.includes(text)) {
                favs = favs.filter(x => x !== text);
                el.classList.remove('active');
            } else {
                favs.push(text);
                el.classList.add('active');
            }
            localStorage.setItem('z_favs', JSON.stringify(favs));
            this.updateFavBadge();
        },

        updateFavBadge: function() {
            const btn = document.querySelector('.nav-item[data-tab="fav"]');
            if (!btn) return;
            let badge = btn.querySelector('.nav-badge');
            let count = 0;
            try { count = JSON.parse(localStorage.getItem('z_favs') || '[]').length; } catch (e) {}
            if (!count) { if (badge) badge.remove(); return; }
            if (!badge) { badge = make('span', 'nav-badge'); btn.appendChild(badge); }
            badge.textContent = count > 99 ? '99+' : String(count);
        },

        showResumePill: function() {
            let saved = '';
            try { saved = (localStorage.getItem('z_name') || '').trim(); } catch (e) {}
            if (!saved || saved === this.input.value.trim()) return;
            if (document.getElementById('z-resume')) return;
            const pill = make('button', 'resume-pill', '↻ زخارف «' + saved + '»');
            pill.type = 'button';
            pill.id = 'z-resume';
            pill.addEventListener('click', () => {
                this.input.value = saved;
                pill.remove();
                if (this.generate) this.generate();
            });
            document.body.appendChild(pill);
        },

        shareImage: function(text) {
            const W = 1080, H = 1080;
            const c = document.createElement('canvas');
            c.width = W; c.height = H;
            const ctx = c.getContext('2d');
            if (!ctx) return;
            const grad = ctx.createLinearGradient(0, 0, W, H);
            grad.addColorStop(0, '#136f63');
            grad.addColorStop(1, '#7c3aed');
            ctx.fillStyle = grad;
            ctx.fillRect(0, 0, W, H);
            ctx.fillStyle = 'rgba(255,255,255,.10)';
            ctx.fillRect(56, 56, W - 112, H - 112);
            ctx.textAlign = 'center';
            ctx.textBaseline = 'middle';
            // Use the biggest font that still fits the image box (so the
            // decoration fills most of the card).
            const maxW = W - 160;
            const maxH = H - 160;
            const wrap = (fs) => {
                ctx.font = 'bold ' + fs + 'px system-ui, -apple-system, "Segoe UI", Roboto, "Noto Sans Arabic", Arial, sans-serif';
                const words = String(text).split(' ');
                const lines = [];
                let line = '';
                words.forEach(w => {
                    const t = line ? line + ' ' + w : w;
                    if (ctx.measureText(t).width > maxW && line) { lines.push(line); line = w; }
                    else line = t;
                });
                if (line) lines.push(line);
                return lines;
            };
            let best = null;
            for (let fs = 240; fs >= 40; fs -= 4) {
                const lines = wrap(fs);
                const lineH = fs * 1.35;
                if (lines.some(l => ctx.measureText(l).width > maxW)) continue;
                if (lines.length * lineH <= maxH) { best = { fs: fs, lines: lines, lineH: lineH }; break; }
            }
            if (!best) {
                const lines = wrap(40);
                best = { fs: 40, lines: lines, lineH: 54 };
            }
            ctx.font = 'bold ' + best.fs + 'px system-ui, -apple-system, "Segoe UI", Roboto, "Noto Sans Arabic", Arial, sans-serif';
            const startY = H / 2 - ((best.lines.length - 1) * best.lineH) / 2;
            ctx.fillStyle = '#fff';
            best.lines.forEach((l, i) => ctx.fillText(l, W / 2, startY + i * best.lineH));
            c.toBlob((blob) => {
                if (!blob) return;
                const file = new File([blob], 'zakhrafa.png', { type: 'image/png' });
                if (navigator.canShare && navigator.canShare({ files: [file] })) {
                    navigator.share({ files: [file], title: 'زخرفة' }).catch(() => {});
                    return;
                }
                const a = document.createElement('a');
                a.href = URL.createObjectURL(blob);
                a.download = 'zakhrafa.png';
                document.body.appendChild(a);
                a.click();
                a.remove();
                setTimeout(() => URL.revokeObjectURL(a.href), 3000);
            }, 'image/png');
        },

        copy: function(text, button) {
            const done = () => {
                const old = button.textContent;
                button.textContent = 'تم النسخ';
                button.classList.add('copied');
                setTimeout(() => {
                    button.textContent = old;
                    button.classList.remove('copied');
                }, 1300);
            };
            if (navigator.clipboard && navigator.clipboard.writeText) {
                navigator.clipboard.writeText(text).then(done).catch(() => this.fallbackCopy(text, done));
            } else {
                this.fallbackCopy(text, done);
            }
        },

        fallbackCopy: function(text, done) {
            const ta = document.createElement('textarea');
            ta.value = text;
            ta.setAttribute('readonly', '');
            ta.style.position = 'fixed';
            ta.style.top = '-999px';
            document.body.appendChild(ta);
            ta.select();
            try { document.execCommand('copy'); } catch (e) {}
            document.body.removeChild(ta);
            done();
        }
    };

    window.ZakhrafaUI = UI;
})();
