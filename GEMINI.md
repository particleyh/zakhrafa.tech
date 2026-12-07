# Zakhrafa (زخرفة) - Engineering Standards

## Website (html/)
- **Build before deploy:** run `node scripts/build.mjs` — it bakes the initial results into the HTML (`scripts/prerender.mjs`), inlines `css/style.css`, and content-hashes the JS URLs (so assets can be cached forever). Re-run after changing the engine, CSS, JS, sample words, or filters.
- **CSS:** Always use `/css/style.css`. Avoid inline styles.
- **JS Engine:** Core logic lives in `/js/zakhrafa-engine.js`.
- **UI Logic:** Common UI interactions (generate, copy, results grid) live in `/js/ui.js`.
- **Pages:** Sub-pages (arabic, pubg, etc.) should use the same shared assets to ensure consistency.

## Android Apps (app/)
- **Architecture:** Multi-module Gradle project.
  - `:engine`: Shared Kotlin library for decoration logic.
  - `:app`: Decorator application (Jetpack Compose).
  - `:keyboard`: Keyboard application (InputMethodService).
- **Tech Stack:** Kotlin 2.0, Compose, Material 3, JDK 21.
- **Standards:**
  - Use `libs.versions.toml` for dependency management.
  - Keep the engine pure and platform-agnostic where possible.
  - UI should be responsive and support RTL by default.

## Deployment
- **Web:** Cloudflare Worker `zakhrafa-tech` (`worker.js` + static assets from `html/`), custom domains zakhrafa.tech and www.zakhrafa.tech. Deploy: `npx wrangler deploy` (account pinned in `wrangler.toml`). The old Nginx root `/var/www/zakhrafa.tech/html` no longer serves the site.
- **Ads:** AdSense `ca-pub-6836739956383572`; verification meta + loader in every page `<head>`, slots via `html/js/ads.js` (`<div class="ad-wrap" data-ad="responsive|article">`), `html/ads.txt`.
- **Android:** Build using `./gradlew assembleRelease`. Sign using `apksigner`.
