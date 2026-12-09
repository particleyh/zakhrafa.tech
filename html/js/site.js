/* Site-wide enhancements that must work on every page (footer share + PWA). */
(function () {
  var SITE = 'https://zakhrafa.tech';
  var INVITE = 'منصة زخرفة لزخرفة الأسماء 🔥\nادعوك لتجربتها: زخرف اسمك وحمّل الزخارف بضغطة\n' + SITE;

  function copyText(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      return navigator.clipboard.writeText(text).catch(function () {});
    }
    var ta = document.createElement('textarea');
    ta.value = text;
    ta.setAttribute('readonly', '');
    ta.style.position = 'fixed';
    ta.style.top = '-999px';
    document.body.appendChild(ta);
    ta.select();
    try { document.execCommand('copy'); } catch (e) {}
    document.body.removeChild(ta);
    return Promise.resolve();
  }

  function makeShareSheet() {
    if (document.getElementById('z-share-overlay')) return;

    var overlay = document.createElement('div');
    overlay.className = 'edit-overlay';
    overlay.id = 'z-share-overlay';

    var card = document.createElement('div');
    card.className = 'edit-card';

    var title = document.createElement('div');
    title.className = 'edit-title';
    title.textContent = 'شارك زخرفة مع أصدقائك 💚';

    var msg = document.createElement('div');
    msg.className = 'share-msg';
    msg.textContent = INVITE;

    var actions = document.createElement('div');
    actions.className = 'share-actions';

    function addLink(href, label) {
      var a = document.createElement('a');
      a.href = href;
      a.target = '_blank';
      a.rel = 'noopener';
      a.className = 'share-btn';
      a.textContent = label;
      actions.appendChild(a);
    }

    var shareText = 'منصة زخرفة لزخرفة الأسماء — ادعوك لتجربتها: ' + SITE;
    addLink('https://wa.me/?text=' + encodeURIComponent(INVITE), 'واتساب');
    addLink('https://t.me/share/url?url=' + encodeURIComponent(SITE) + '&text=' + encodeURIComponent(shareText), 'تيليجرام');
    addLink('https://twitter.com/intent/tweet?text=' + encodeURIComponent(INVITE), 'X (تويتر)');
    addLink('https://www.facebook.com/sharer/sharer.php?u=' + encodeURIComponent(SITE), 'فيسبوك');

    var copyBtn = document.createElement('button');
    copyBtn.type = 'button';
    copyBtn.className = 'share-btn copy';
    copyBtn.textContent = 'نسخ النص';
    copyBtn.addEventListener('click', function () {
      copyText(INVITE).then(function () {
        copyBtn.textContent = '✓ تم النسخ';
        setTimeout(function () { copyBtn.textContent = 'نسخ النص'; }, 1200);
      });
    });
    actions.appendChild(copyBtn);

    if (navigator.share) {
      var nativeBtn = document.createElement('button');
      nativeBtn.type = 'button';
      nativeBtn.className = 'share-btn copy';
      nativeBtn.textContent = 'مشاركة أخرى…';
      nativeBtn.addEventListener('click', function () {
        navigator.share({ title: 'منصة زخرفة', text: shareText, url: SITE }).catch(function () {});
      });
      actions.appendChild(nativeBtn);
    }

    var closeBtn = document.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'btn-filter edit-cancel';
    closeBtn.textContent = 'إغلاق';

    card.appendChild(title);
    card.appendChild(msg);
    card.appendChild(actions);
    card.appendChild(closeBtn);
    overlay.appendChild(card);

    function close() {
      overlay.remove();
      document.body.style.overflow = '';
    }
    closeBtn.addEventListener('click', close);
    overlay.addEventListener('click', function (e) { if (e.target === overlay) close(); });
    document.body.style.overflow = 'hidden';
    document.body.appendChild(overlay);
  }

  function shareSite() {
    // Copy the invite text first, then show the share buttons.
    copyText(INVITE);
    makeShareSheet();
  }

  function addFooterButton() {
    var footer = document.querySelector('.site-footer');
    if (!footer || footer.querySelector('.footer-share')) return;
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'footer-share';
    btn.textContent = '📤 شارك الموقع';
    btn.addEventListener('click', shareSite);
    footer.appendChild(btn);
  }

  function registerSW() {
    if (!('serviceWorker' in navigator)) return;
    var host = location.hostname;
    if (host !== 'zakhrafa.tech' && host !== 'www.zakhrafa.tech') return;
    navigator.serviceWorker.register('/sw.js').catch(function () {});
  }

  function boot() {
    addFooterButton();
    registerSW();
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
  else boot();
})();
