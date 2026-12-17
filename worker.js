export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    // One canonical host: www 301s to zakhrafa.tech,
    // keeping path and query, so Google never sees duplicate copies.
    if (url.hostname === 'www.zakhrafa.tech') {
      url.hostname = 'zakhrafa.tech';
      url.protocol = 'https:';
      return Response.redirect(url.toString(), 301);
    }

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

    // Permanently removed articles: 410 tells Google to drop them (and their
    // outbound links) without treating them as a temporary error.
    let gonePath = url.pathname;
    try { gonePath = decodeURIComponent(url.pathname); } catch (_) {}
    const gonePrefixes = [
      '/articles/al3ab-games',
      '/articles/chatdardsha',
      '/articles/millionaire-game',
      '/articles/رسالة-مجهولة-بزخرفة-الاسم'
    ];
    if (gonePrefixes.some((p) => gonePath === p || gonePath.startsWith(p + '/') || gonePath === p + '.html')) {
      return new Response('410 Gone', {
        status: 410,
        headers: { 'Content-Type': 'text/plain; charset=utf-8', 'Cache-Control': 'no-store' }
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
    // CSS/JS URLs are content-hashed by scripts/build.mjs, so they can be cached
    // forever; a deploy changes the hash and the new HTML points at a new URL.
    if (path.startsWith('/css/') || path.startsWith('/js/')) {
      const headers = new Headers(res.headers);
      headers.set('Cache-Control', 'public, max-age=31536000, immutable');
      return new Response(res.body, { status: res.status, statusText: res.statusText, headers });
    }
    return res;
  }
};
