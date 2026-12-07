/* AdSense for zakhrafa.tech — same account and ad units as chatdardsha.com
   (chatdardsha: frontend/src/components/AdSlot.tsx). A page marks a slot with
   <div class="ad-wrap" data-ad="responsive|article"></div>; mount() fills it.
   Slots sit between sections, never inside the results grid of copy buttons. */
(function () {
  var CLIENT = "ca-pub-6836739956383572";
  var UNITS = {
    responsive: { slot: "2845844088", attrs: { "data-ad-format": "auto", "data-full-width-responsive": "true" } },
    article: { slot: "8791908558", attrs: { "data-ad-format": "fluid", "data-ad-layout": "in-article" } }
  };
  // Approved property only: localhost and workers.dev previews never request an ad.
  var allowed = location.hostname === "zakhrafa.tech" || location.hostname === "www.zakhrafa.tech";

  function loadScript() {
    if (document.getElementById("adsbygoogle-js")) return;
    var s = document.createElement("script");
    s.id = "adsbygoogle-js";
    s.async = true;
    s.crossOrigin = "anonymous";
    s.src = "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js?client=" + CLIENT;
    document.head.appendChild(s);
  }

  function push(ins) {
    try { (window.adsbygoogle = window.adsbygoogle || []).push({}); } catch (e) { /* ad blocker: never break the page */ }
  }

  function mount(root) {
    var wraps = Array.prototype.slice.call((root || document).querySelectorAll(".ad-wrap[data-ad]:not([data-mounted])"));
    if (!wraps.length) return;
    if (!allowed) { wraps.forEach(function (w) { w.remove(); }); return; }
    var slots = wraps.map(function (w) {
      var u = UNITS[w.getAttribute("data-ad")] || UNITS.responsive;
      var ins = document.createElement("ins");
      ins.className = "adsbygoogle";
      ins.style.display = "block";
      ins.setAttribute("data-ad-client", CLIENT);
      ins.setAttribute("data-ad-slot", u.slot);
      for (var k in u.attrs) ins.setAttribute(k, u.attrs[k]);
      w.setAttribute("data-mounted", "");
      w.appendChild(ins);
      return ins;
    });
    // Lazy: request only when a slot is near the viewport and laid out (a 0px-wide
    // push is marked done by AdSense with no ad, leaving a blank box for good).
    if (typeof IntersectionObserver === "undefined") { loadScript(); slots.forEach(push); return; }
    var io = new IntersectionObserver(function (entries) {
      entries.forEach(function (e) {
        if (!e.isIntersecting || !e.target.offsetWidth) return;
        io.unobserve(e.target);
        // Load the AdSense script only now: it used to load on page load, and
        // Auto ads injected late ads that wrecked LCP/CLS on mobile.
        loadScript();
        push(e.target);
      });
    }, { rootMargin: "200px" });
    slots.forEach(function (ins) { io.observe(ins); });
  }

  window.zakhrafaAds = { mount: mount };
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", function () { mount(); });
  else mount();
})();
