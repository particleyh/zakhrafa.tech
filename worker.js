const ROBOTS = `User-agent: *
Allow: /
Disallow: /upload-logo.php
Disallow: /uploads/
Disallow: /*.apk$
Disallow: /*.aab$
Disallow: /*.zip$

# Training / AI crawlers (search engines such as Googlebot and Bingbot are not blocked)
User-agent: Amazonbot
Disallow: /
User-agent: Applebot-Extended
Disallow: /
User-agent: Bytespider
Disallow: /
User-agent: CCBot
Disallow: /
User-agent: ClaudeBot
Disallow: /
User-agent: Diffbot
Disallow: /
User-agent: Google-Extended
Disallow: /
User-agent: GPTBot
Disallow: /
User-agent: omgili
Disallow: /
User-agent: anthropic-ai
Disallow: /
User-agent: Claude-Web
Disallow: /
User-agent: cohere-ai
Disallow: /
User-agent: MistralAI-Training
Disallow: /
User-agent: meta-externalagent
Disallow: /
User-agent: GoogleOther
Disallow: /
User-agent: Baiduspider
Disallow: /
User-agent: PetalBot
Disallow: /
User-agent: AwarioSmartBot
User-agent: AwarioRssBot
Disallow: /
User-agent: Google-CloudVertexBot
Disallow: /
User-agent: QualifiedBot
Disallow: /
User-agent: Cotoyogi
Disallow: /
User-agent: ICC-Crawler
Disallow: /
User-agent: atlassian-bot
Disallow: /
User-agent: FishBot
Disallow: /
User-agent: BorderxBot
Disallow: /
User-agent: NavuBot
Disallow: /
User-agent: SemrushBot-SWA
Disallow: /
User-agent: WARDBot
Disallow: /
User-agent: magpie-crawler
Disallow: /
User-agent: KimiBot
Disallow: /
User-agent: CitibotSiteCrawler
Disallow: /

Sitemap: https://zakhrafa.tech/sitemap.xml
`;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    if (url.pathname === '/api/styles.json') {
      const data = {
        version: 1,
        updated: new Date().toISOString().split('T')[0],
        totalStyles: 317,
        arabicCount: 139,
        englishCount: 65,
        styles: []
      };
      return new Response(JSON.stringify(data, null, 2), {
        headers: {
          'Content-Type': 'application/json; charset=utf-8',
          'Access-Control-Allow-Origin': '*',
          'Cache-Control': 'public, max-age=86400'
        }
      });
    }

    if (url.pathname === '/robots.txt') {
      // Serve our own file so Cloudflare's managed robots.txt (Content-Signal)
      // doesn't get prepended — that unknown directive fails Lighthouse's SEO
      // audit even though Google ignores it.
      return new Response(ROBOTS, {
        headers: { 'Content-Type': 'text/plain; charset=utf-8', 'Cache-Control': 'public, max-age=3600' }
      });
    }

    if (url.pathname === '/__worker-canary') {
      return new Response('NEW-WORKER-022be9b', {
        headers: { 'Cache-Control': 'no-store' }
      });
    }

    if (url.pathname === '/privacy-policy.html') {
      const req = new Request(new URL('/privacy-policy', url), request);
      const res = await env.ASSETS.fetch(req);
      const headers = new Headers(res.headers);
      headers.set('Cache-Control', 'no-store');
      return new Response(res.body, { status: res.status, statusText: res.statusText, headers });
    }

    if (url.pathname === '/privacy-policy') {
      const request2 = new Request(new URL('/privacy-policy-app', url), request);
      const res = await env.ASSETS.fetch(request2);
      const headers = new Headers(res.headers);
      headers.set('Cache-Control', 'no-store');
      return new Response(res.body, { status: res.status, statusText: res.statusText, headers });
    }

    const res = await env.ASSETS.fetch(request);
    // Long-cache immutable static files. HTML/CSS/JS keep revalidating so
    // deploys are picked up immediately; fonts and images rarely change.
    const path = url.pathname;
    if ((path.startsWith('/fonts/') && /\.woff2$/i.test(path)) || /\.(png|ico|webp|jpe?g|svg|gif)$/i.test(path)) {
      const headers = new Headers(res.headers);
      headers.set('Cache-Control', path.endsWith('.woff2')
        ? 'public, max-age=2592000'
        : 'public, max-age=604800');
      return new Response(res.body, { status: res.status, statusText: res.statusText, headers });
    }
    // CSS/JS: serve from cache instantly and revalidate in the background, so
    // page-to-page navigation doesn't pay a round-trip for every asset.
    if (path.startsWith('/css/') || path.startsWith('/js/')) {
      const headers = new Headers(res.headers);
      headers.set('Cache-Control', 'public, max-age=300, stale-while-revalidate=86400');
      return new Response(res.body, { status: res.status, statusText: res.statusText, headers });
    }
    return res;
  }
};
